# Test backlog — every test still owed

**Why this file exists (owner, 2026-09-29):** development goes feature-first. Device tests, measurements and
optimisation happen later, one by one, in the owner's spare time. This file is the single list of what has been
built but **not yet tested on real devices**, so nothing is forgotten when work moves on to the next topic.

**Rules (also in `AGENTS.md` §35):**
- Any AI that finishes work without its device/manual test adds the test here **in the same session**, before
  moving to another topic. The owner changing topic is not a reason to skip this.
- When the owner reports a result, record it in the test's **Status** line *and* in the [Results log](#results-log),
  then update the source (the ERROR entry, plan or component doc).
- A **FAIL** gets an `ERROR-NNN` entry in `logs/errors.md`; link it from the test.
- Never delete a test. Mark it `PASS`, `FAIL (ERROR-NNN)`, `BLOCKED (why)` or `OBSOLETE (why)`.
- Status values: `TODO` → `PASS` / `FAIL` / `BLOCKED` / `OBSOLETE`. Add the date, build (commit) and devices.

**Order:** do the functional tests (sections 1–4) first, in any order. Do the measurements (section 5) last,
because their numbers tune the code (owner decision P8, `docs/network/PRESENCE-CONNECTIONS-PLAN.md`).

**Full inventory (2026-11-06):** [`TEST-BACKLOG-AUDIT-2026-11-06.md`](TEST-BACKLOG-AUDIT-2026-11-06.md) lists every
test heading that is not fully passed (767 headings: 681 TODO, 5 partial, 6 blocked, 30 no recorded status, 14 other
non-pass, 1 fail; only 15 PASS and 15 automated-but-device-owed). Radio is 85 of the 752 not-fully-passed headings; the
rest are calls/PTT, groups/swarm, hub/server/console, chat/UI/search, network/release and performance. The chat redesign
merge added `CHATUI-01..16` after that snapshot: 2 PASS, 1 PARTIAL, 13 TODO; live non-pass is 766.

## 0. Before any test session

- **Build:** install the current Android build on every phone, and use the latest desktop build
  (`dist/Flash-desktop-portable-<date>.zip` or `:desktop:run`). Note the commit (`git log --oneline -1`).
- **Logs:** follow [`docs/calling/CALL-TEST-LOGGING.md`](../calling/CALL-TEST-LOGGING.md) §1.
  - Phone: `adb logcat -v time > phone-<name>.txt`, started before the test.
  - Desktop: copy `%USERPROFILE%\.flash\desktop.log` **before relaunching Flash**, because it is overwritten at
    every launch.
- **Screen-off tests on Infinix/Transsion phones:** the "Hiber" freezer stops Flash about 10 s after screen-off
  (ERROR-074). Grep logcat for `Hiber` before trusting any screen-off result. The user-side workaround is in
  `docs/android-platform-notes.md` (2026-09-28).
- **Devices seen so far:** BelFone SCP810 (Android 8.1, LOW), Infinix (API 34, Transsion), V760, Flash Meerkat
  (W999), Samsung, and two Windows desktops. Use whatever is available; write down which.

---

## 1. Recent call fixes (2026-09-29)

### MODREV-01 — Voice pause excludes audio

- **Setup:** Android and Windows with working microphones and a paired recipient.
- **Steps:** Lock a recording, say a short phrase, tap Pause, say a different phrase, resume, say a third phrase, and send. Execute once on each platform and once more with the app closed while paused.
- **Pass:** The recipient hears the first and third phrases and the elapsed display excludes the paused time. Closing the app discards the draft and releases capture.
- **Source:** [UI-020](../ui/voice-message.md).
- **Status: TODO**

### MODREV-02 — Android service entry and discoverability

- **Setup:** Android 14 or later with Flash Quick Settings tile installed and an active chat or transfer. Enable calls, PTT, and a connected radio where available.
- **Steps:** Hide and reshow discoverability from the tile while the app is open, then repeat from the Quick Settings shade while a file is transferring. End a call or PTT session immediately after starting it. Trigger a background radio service start.
- **Pass:** Device advertisements toggle and active transfers keep progressing. Chats remain usable. Logcat has no foreground-service startup timeout or uncaught start refusal. Screen-share, PTT, radio, and announcement notifications occupy distinct slots.
- **Source:** [Android platform notes](../android-platform-notes.md).
- **Status: TODO**

### MODREV-03 — Cross-route resume and destination write failure

- **Setup:** A desktop, a phone, an enrolled test Hub, a multi-gigabyte file, and a constrained test save volume.
- **Steps:** Interrupt a mostly received LAN file and retry through Hub. Repeat Hub-to-LAN once with the destination peer gone before handoff. Separately force destination placement to fail after a staged receive.
- **Pass:** Heap remains bounded during adoption, final SHA-256 matches, the failed handoff remains recoverable, and a staging file that cannot be published shows Failed without a successful completion.
- **Source:** [Module review remediation](../audit/2026-11-19-feature-module-remediation.md).
- **Status: TODO**

### MODREV-04 — Hub policy and lagging directory

- **Setup:** Enroll a sender and two joining devices. Use a public-to-members group with open joining and a separate group that requires approval.
- **Steps:** Use a single open-group link from both devices. Change the group's join policy and retry the old link. Apply a membership update on the sender while the recipient's directory refresh is delayed, send an encrypted message, then allow sync to complete. Open Admin Devices and replace a test device with two distinct groups selected. Rotate the phone with a group draft open, then press Create twice quickly. Repeat for a personal group.
- **Pass:** Both open-group joins succeed, the old link stops resolving once policy changes, approval requests remain pending, and the encrypted message appears once the recipient catches up without reconnecting. Both selected replacement groups appear on the invite. The draft retains its title and members and rapid taps create one group.
- **Source:** [ADR-366](../decisions.md#adr-366--separate-join-link-validity-from-roster-updates-and-scope-announcement-retries).
- **Status: TODO**

### MODREV-05 — Windows local store and media lifecycle

- **Setup:** A disposable Windows profile and inline playback fixtures. Use a separate copy of the encrypted state for lock and key failure checks.
- **Steps:** Reopen a running Flash instance. Repeat using a state directory that cannot be opened. Open Flash with an unreadable encrypted database copy. Play and close several voice notes and videos.
- **Pass:** A duplicate launch activates the existing app. An inaccessible state directory surfaces an error. The unreadable database remains in place and the warning identifies chat and restart recovery as unavailable. Closing voice playback or switching chats releases the player.
- **Source:** [Module review remediation](../audit/2026-11-19-feature-module-remediation.md).
- **Status: TODO**

### MODREV-06 — Mixed-route group calling, PTT disconnect, and radio reconnect recovery

- **Setup:** Three devices (two on the same LAN, one off-LAN via an enrolled Hub with TURN), a PTT-capable pair, and a paired handheld radio.
- **Steps:** Start a 3-way group call mixing the LAN peer and off-LAN peer and sustain beyond one TURN credential renewal window. Start a PTT talk/listen session and abruptly disconnect the active peer's Wi-Fi/session. Temporarily take the radio out of range past fast retry exhaustion, then power it back on and retry a message.
- **Pass:** LAN legs connect via host candidates while off-LAN legs use Hub ICE without `groupId` mismatches, and media survives TURN rotation. Disconnecting a PTT peer frees the listening floor immediately without a 5-second stall and `shutdown()` sends `Stop`/`Leave`. Radio reconnects automatically via slow background probe without duplicate bubbles on retry, and attachments remain refused during transient disconnects.
- **Source:** [ADR-367](../decisions.md#adr-367--independent-join-link-keys-per-leg-call-ice-resolution-and-non-destructive-desktop-db-recovery).
- **Status: TODO**

### MODREV-07 — Media viewer rotation, Windows seek/speed, and Android notification/widget entry

- **Setup:** Android phone (portrait/landscape rotation enabled), Windows desktop with an H.264/AAC MP4 video and voice notes, and Flash home-screen widget.
- **Steps:** Open a video in Android `FlashMediaViewer`, mute it, seek mid-clip, and rotate the device. On Windows, seek immediately on video open, toggle mute, and play a voice note at 1x, 1.5x, and 2x. Tap the Flash widget Send action and tap Cancel on an active group-origin transfer notification vs a 1:1 transfer notification.
- **Pass:** Android restores the viewer, playback position, and mute state across rotation. Windows seeks cleanly without stalling or killing playback and plays voice notes at 1.5x/2x without pitch shift. Widget Send opens the file picker; notification Cancel refuses group-origin cancellation while cancelling 1:1 transfers within the ANR window.
- **Source:** [Module review remediation](../audit/2026-11-19-feature-module-remediation.md).
- **Status: TODO**


### CALL-01 — Calls from the phone hosting the Wi-Fi hotspot (ERROR-079, ADR-054)
- **Setup:** phone A hosts the hotspot; phone B and a desktop join it.
- **Steps:**
  1. Group video call started from A.
  2. Group video call started from B, with A joining.
  3. 1:1 calls A ↔ B and A ↔ desktop.
  4. If a Samsung is available, repeat with it as the host (its interface is `swlan0`).
- **Pass:** every leg reaches `Connected`. A's logcat shows `WebRTC local network reported: ap0 [<ip>] handle=0` and
  the engine line ends `localNet=true`.
- **On fail:** capture `adb logcat | grep -iE "local network|NetworkMonitor|BindSocket|ice="` from A.
- **Status:** TODO

### CALL-02 — Desktop on webrtc-java 0.19.0 (ADR-054)
- **Setup:** the new portable build on **both** PCs.
- **Steps:** a 1:1 audio call, a 1:1 video call, and a group video call with phones. Switch the camera, microphone
  and speaker during a call. Do three calls in a row without restarting Flash.
- **Pass:**
  - No crash, and audio and video work in both directions.
  - `CALL_DIAG leg=` lines show `vin`/`vout` numbers.
  - Private memory after each hang-up does not climb from call to call.
- **Status:** TODO

### CALL-03 — Desktop memory stays flat, and idle heap is returned (ERROR-075, ERROR-078, EXP-017)
- **Steps:** run a 4-person video call for 5+ minutes, hang up, and wait 1 minute idle. Read Task Manager's
  "Memory (private working set)" at each step.
- **Pass:**
  - `CALL_DIAG proc committed=` stays flat during the call. It was 620–631 MB on 2026-09-29 with the leak fixed,
    versus +52 MB/s before.
  - After a minute idle, memory is below the 527 MB measured before `-Xms64m -XX:G1PeriodicGCInterval=30000`.
- **Record:** the numbers in EXP-017 or a new EXP entry.
- **Status:** TODO

### CALL-04 — Late joiner connects (ERROR-076)
- **Steps:** start a 3-way group call, then have a 4th device join after it is running. Repeat with the joiner
  leaving and rejoining.
- **Pass:** the late joiner's legs connect, with no `CERTIFICATE_UNKNOWN`/DTLS failure, and no second offer within
  3 s of the first in `GROUP_CALL` lines.
- **Status:** TODO

### CALL-05 — "Send smaller video in groups" (ADR-053)
- **Steps:**
  1. Turn the setting on in Settings, then run a 3–4 person video call.
  2. Separately, with the setting off, let the CPU banner appear on a desktop and tap **Send smaller**.
- **Pass:**
  - With the setting on, `CALL_DIAG` shows `sending={…=360…}` with 3+ watchers and 540 with 2. `vout … enc=` times
    drop compared with the setting off.
  - The banner tap turns the setting on, it shows in Settings, and it takes effect within 1–2 s.
- **Status:** TODO

### CALL-06 — Desktop sends 640x360 although 720 was granted (anomaly, EXP-017)
- **Steps:** a group video call from a desktop with one watcher on 5 GHz or Ethernet.
- **Pass:** `vout` height matches the granted height (`sending={…=720}`, `limit=none`). If it stays 360, find out
  whether the camera mode or the encoder scales it down (`[webrtc-jvm] camera … opened at` on the console).
- **Status:** TODO

### CALL-07 — Two desktops pair (ERROR-077)
- **Steps:** two fresh desktop installs on the same LAN; pair them; chat, then make a call between them.
- **Pass:**
  - Pairing completes and each desktop shows a unique animal/fruit default name.
  - No `own key` TOFU refusal for the real peer.
- **Status:** TODO

## 2. Group calling plan (`docs/calling/GROUP-VIDEO-PLAN.md`, G1–G7)

### GRP-01 — One video per participant (G1, UI-050b)
- **Steps:** 3 devices in a video call; then one leaves.
- **Pass:**
  - Each device sees both other videos.
  - When one leaves, only that tile disappears, with no black flash on the others.
  - On Android the local PiP draws above the tiles. If it doesn't, give the PiP `setZOrderMediaOverlay(true)`.
- **Status:** PARTIAL (owner-reported 2026-10-02). The owner ran a video call with **3 devices** and another with
  **4 devices** and puts the realistic limit at 3 to 4 devices. Not recorded: which build, which devices, the log
  lines, how the call looked on each. Still TODO from this test: the "one leaves, only that tile disappears, no
  black flash" check, the Android PiP z-order check, and a log review for the `video sender tuned` /
  `CALL_DIAG` lines. The pass lines above are not marked done until those are reported.

### GRP-02 — Network band detection (G2)
- **Steps:** open the call stats badge on Android and desktop on 5 GHz, 2.4 GHz and Ethernet (as available), and on
  a phone hosting the hotspot.
- **Pass:**
  - The correct band shows on each device.
  - The hotspot host shows no band, and its peers' links take the other end's band.
  - `WifiInfo.getFrequency()` is not redacted without the location permission on the Infinix (API 34) and the V760.
- **Status:** TODO

### GRP-03 — Video only on request (G3)
- **Steps:** 3 devices on MEDIUM/HIGH tier, all cameras on, nobody focused; then focus one person.
- **Pass:**
  - With nobody requesting, no outbound video appears in the stats.
  - Outbound video appears only on legs that requested it.
  - The desktop honours `active=false`. If it doesn't, the plan's fallback is `replaceTrack`.
  - `media-source` `audioLevel` is present on Android and desktop (the speaking indicator works).
- **Status:** TODO

### GRP-04 — LOW device follows the speaker (G3, G5, UI-050c)
- **Steps:** a LOW phone (e.g. BelFone) in a 3-way video call; the others take turns speaking; tap a chip, then tap
  it again.
- **Pass:**
  - The LOW phone receives one video, and the main tile follows the speaker after about 2 s.
  - A chip tap moves the video within about 1 s (note the keyframe delay). A second tap returns to the speaker.
- **Status:** TODO

### GRP-05 — Pin on MEDIUM/HIGH (G5, UI-050c)
- **Steps:** tap a grid tile; tap someone outside the receive limit; use TalkBack on the tiles and chips.
- **Pass:**
  - A tap pins, and a tap on the pinned tile unpins.
  - Pinning someone outside the limit swaps them in.
  - TalkBack reads the pin/unpin labels.
- **Status:** TODO

### GRP-06 — Old build in the same call (G3, ADR-049)
- **Steps:** one device on a build from before 2026-09-28 joins a group video call with current builds.
- **Pass:** the old device still sends and receives video, and nobody's call breaks.
- **Status:** TODO

### GRP-07 — Budgets by tier and band (G4)
- **Steps:**
  1. A 3-way call on 2.4 GHz with 3+ watchers of one HIGH sender; then one watcher leaves.
  2. The same on 5 GHz.
- **Pass:**
  - On 2.4 GHz, outbound `frameHeight` is 360 on every leg, and returns to 540 about 5 s after one watcher leaves.
  - On 5 GHz, per-leg `frameHeight` follows the requested height.
  - Measured bitrates are within the plan's §4.2 table.
- **Status:** TODO

### GRP-08 — Health warnings (G6, UI-050d)
- **Steps:**
  1. On the BelFone, `adb shell cmd thermalservice override-status 2`: expect the WARM banner. Tap **Show fewer**,
     then **Show all**.
  2. `override-status 3`: expect the HOT banner; another device tries to focus this one.
  3. Reset with `override-status 0` and run a normal call.
- **Pass:**
  - Show fewer → compact layout plus the pill; Show all → back to the grid.
  - HOT → one video, and the other device's request is turned down with `thermal`.
  - A normal call shows no banner.
  - `decoderImplementation` is reported on both Android and desktop.
- **Record:** the CPU % of a normal 3-way call (it feeds MEAS-05).
- **Status:** TODO

### GRP-09 — Call size caps (G7, ADR-050)
- **Steps:** a debug build with `FlashGroupCallLimits` lowered to 3; a 4th device tries to join.
- **Pass:** the 4th device gets a clear "Call is full" end; the 3 in the call are unaffected.
- **Status:** BLOCKED for real group sizes until vouched groups (GV, ADR-044) land; the debug-build check can run
  now.

### GRP-10 — Where group video stops being usable (owner report 2026-10-02)
- **Why:** the owner tested 3 and 4 devices in a video call and calls 3 to 4 the realistic limit (GRP-01). The
  code still allows 8 video participants (`FlashGroupCallLimits`) and the per-tier budgets in
  `GROUP-VIDEO-PLAN.md` are design estimates. One owner observation on unrecorded devices is not a measured limit.
- **Steps:** on a hotspot or a 5 GHz network, run video calls of 3, 4, 5, 6 and 8 devices if that many are
  available, cameras on, everyone watching everyone for 5 minutes each. Record the build and every device with
  its tier and band.
- **Pass (this is a measurement; the result may move the figure):**
  - For each size: received fps and freeze count per tile, `CALL_DIAG proc cpu=`, battery drop and temperature
    on the weakest phone, and whether the health warnings (GRP-08) fire.
  - A written answer: the largest size that stays usable on a LOW, a MEDIUM and a HIGH phone. Compare it with
    the 3 to 4 figure; if they differ, update the deck/README wording and decide whether to lower the code cap.
- **Source:** GRP-01 owner report; `docs/calling/GROUP-VIDEO-PLAN.md` section 8; feeds MEAS-05 and MEAS-09.
- **Status:** TODO

## 3. Presence & connections plan (`docs/network/PRESENCE-CONNECTIONS-PLAN.md`, PC1–PC5)

### PC-01 — Keepalive efficiency (PC1)
- **Steps:**
  1. Two phones plus the desktop with sessions up; screens off for 1 hour (non-Transsion phones, or Hiber handled).
  2. Separately, pair a current build with an older one and leave them idle.
- **Pass:** no peer flaps offline during the hour, and the mixed-version pair stays connected.
- **Status:** TODO

### PC-02 — Connection planner (PC2, ADR-045)
- **Steps:**
  1. Pair two devices immediately after they discover each other.
  2. Connect over a hotspot (gateway probe).
  3. Start a call (auto-dials go quiet).
  4. Toggle Wi-Fi off/on on a device with several peers.
- **Pass:**
  - Pairing works on the first try, and the hotspot client connects to the host.
  - No auto-dial storms during the call.
  - After the Wi-Fi toggle, reconnects are spread over about 2 s (`Auto-connect`/reconnect timestamps), and everyone
    comes back.
- **Status:** TODO

### PC-03 — Connected / Online / Offline dots and dial on demand (PC3, UI-030b)
- **Steps:** watch a newly discovered peer's dot; send a text to a peer showing the ring; use TalkBack.
- **Pass:**
  - A ring (Online) appears before the session lands, then turns solid (Connected).
  - A message to a ring peer delivers (dial on demand, about 1 s).
  - TalkBack reads "Connected" / "Online".
- **Status:** TODO

### PC-04 — Presence sharing (PC4, ADR-046)
- **Setup:** three phones, where user 3 cannot discover user 2 directly (e.g. user 3 is a hotspot client) but
  both are connected to user 1.
- **Steps:**
  1. Check how user 3 shows user 2.
  2. Switch user 2 to Ghost.
  3. Switch user 2 back, then have user 3 message user 2.
- **Pass:**
  - User 3 sees user 2 as Online through user 1.
  - Ghost on user 2 removes the ring on user 3 within about 1 s.
  - The message delivers through the tip dial.
- **Status:** TODO

### PC-05 — Modes ECO / STANDARD / BOOST (PC5, ADR-048)
- **Steps:**
  1. Put two phones and the desktop in each mode in turn.
  2. In ECO, leave the devices idle for 10 min.
  3. Switch modes during a call, and during a transfer.
  4. Cycle the Quick Settings tile.
  5. Run a 1-hour screen-off test per mode.
- **Pass:**
  - ECO holds ≤ 3 neighbours plus active peers.
  - Switching modes drops no call or transfer.
  - The tile cycles Standard → Ghost → Eco → Boost → Off.
  - No flaps in the screen-off runs.
- **Status:** TODO

## Nearby network changes and manual connection

### NEARBY-NET-01 — Windows reconnects while Nearby stays open

- **Setup:** Updated Windows build, Wi-Fi or Ethernet, and a Flash peer on the LAN. Keep the peer app closed for the address-only steps.
- **Steps:** Launch Flash without a LAN, open Nearby, then join Wi-Fi or attach Ethernet. Verify the displayed IP and Flash port. Disconnect and reconnect while remaining on Nearby. Open Flash on the other device afterward.
- **Pass:** The offline panel clears within one polling interval after Windows assigns an IPv4 address. Nearby shows the current address and returns to the offline panel when the last LAN address is lost and no peers or sessions remain. Discovery finds the peer after it starts.
- **Source:** ERROR-1043.
- **Status:** TODO.

### WIN-UPGRADE-01 — Upgrade from the Windows EXE wrapper

- **Setup:** A spare Windows user or PC with the per-user Flash 2.3.0 package and existing Flash state. The standalone 2.3.1 MSI already passed the owner's installed-client check. Use the refreshed `dist/2.3.2` installer from `2457c0fa`. This PC's earlier 2.3.2 is covered by WIN-UPGRADE-02.
- **Steps:** Exit Flash through the tray, launch `Flash-2.3.2.exe`, and reopen Flash after the installer finishes. Repeat from a 2.3.1 installation.
- **Pass:** One Flash 2.3.2 registration remains at the original install path. The version shown in About is 2.3.2 and existing conversations and saved peers are present.
- **Source:** ERROR-1044.
- **Status:** TODO.

### WIN-UPGRADE-02 — Replace the earlier installed Windows 2.3.2

- **Setup:** Prior group voice Flash 2.3.2 with Windows product code `{8C805950-5360-4A1A-9E13-02462985BCD4}` installed under the current user.
- **Steps:** Exit Flash from the tray and run the refreshed EXE from `dist/2.3.2`. Reopen Flash and verify existing chats and peers. Use a separate installation of the earlier build to repeat with the standalone MSI.
- **Pass:** Windows registers only `{1DC2CC2A-C3E2-4346-B9C9-D0A149D43DC5}` at the expected path. Flash reports 2.3.2 and shows its existing state.
- **Source:** ERROR-1051. Upgrade detection and installer payloads passed locally for both refreshed packages. The earlier upgrade from `{71E396C5-0367-38FF-825A-7C841BC98196}` to `{8C805950-5360-4A1A-9E13-02462985BCD4}` was observed at the original install path.
- **Status:** TODO.

### NEARBY-NET-02 — Linux package detects a late network connection

- **Setup:** Build from the Linux packaging branch with the Nearby backport. Use a Linux device with Wi-Fi or Ethernet. Keep the peer app closed for the address-only steps.
- **Steps:** Repeat the Windows sequence in NEARBY-NET-01 on Linux. Try a second network with a different IPv4 address while Nearby stays open.
- **Pass:** The offline panel clears and returns on link transitions, and the displayed address updates when the LAN address changes. A Flash peer on the new LAN is discovered without restarting the app.
- **Source:** ERROR-1043.
- **Status:** TODO.

### NEARBY-NET-03 — Android follows Wi-Fi, Ethernet, and a hosted hotspot

- **Setup:** Physical Android phone with the updated APK and a second Flash peer. Leave cellular data enabled. Keep the peer app closed for the address-only steps.
- **Steps:** Start Nearby with Wi-Fi and hotspot off. Enable Wi-Fi without joining, then join a Wi-Fi LAN without internet. Disconnect, start and stop the hosted hotspot, and repeat with Ethernet if the phone supports it.
- **Pass:** Cellular data and an unassociated Wi-Fi radio leave the no-network panel visible. Acquiring a LAN IPv4 clears it and shows the current address and port without leaving Nearby. Disconnecting the last LAN brings it back after any peer/session presence expires.
- **Source:** ERROR-1043.
- **Status:** TODO.

### NEARBY-NET-04 — A known IP can be used without discovery

- **Setup:** Updated clients and a reachable Flash peer with a known address and listening port. Use an alternate port for one run if available.
- **Steps:** From Nearby's offline panel, open **Connect by IP**. Try an unreachable address and check the normal failure behavior. Then use the reachable peer's IP and port without waiting for discovery, and complete any pairing prompt.
- **Pass:** The offline panel opens the manual dialog. An unreachable address does not hang the app. A reachable peer follows the normal authenticated connection and pairing flow.
- **Source:** ERROR-1043.
- **Status:** TODO.

### NEARBY-NET-05 — Nearby displays multiple reachable interfaces

- **Steps:** On Android, join Wi-Fi while hosting a hotspot. On Windows, connect Wi-Fi and Ethernet to different networks. Open Nearby with discovery quiet, then try manual pairing from each network using the listed address and port.
- **Pass:** Both active IPv4 endpoints are visible. Leaving one network removes its address while the other remains available.
- **Status:** TODO.

## 4. Older device checks still owed

From `logs/errors.md` entries whose status still says a device check is owed. Several may have been covered
by later testing without anyone recording it: confirm, then mark PASS here **and** update the ERROR entry.

| ID | Source | What to check | Status |
|---|---|---|---|
| OLD-01 | ERROR-074 (OPEN) | Transsion Hiber: does the documented user workaround keep Flash reachable with the screen off? | TODO |
| OLD-02 | ERROR-073 (suspected) | After closing Flash on one device, do peers keep dialing a closed port every 5 s? (grep `Auto-connect`) | TODO |
| OLD-03 | ERROR-062 (OPEN) | Phone → desktop image/video send completes (data-port probe) | TODO |
| OLD-04 | ERROR-063 | Video playback in chat on desktop and Android (voice + chat-accept already verified) | TODO |
| OLD-05 | ERROR-064 | The receiver shows progress and speed during an inbound transfer | TODO |
| OLD-06 | ERROR-054–061 | Desktop call audio: two-way audio, AEC, output switch, no buzz (likely covered by recent desktop calls; confirm and close) | TODO |
| OLD-07 | ERROR-046, 047, 050 | PTT: Leave updates the member count on two devices; playout doesn't repeat; a ping reaches every peer | TODO |
| OLD-08 | ERROR-037, 038 | Group media intro and group sync acks on physical devices | TODO |
| OLD-09 | ERROR-035 | All four link-change defects (hotspot host dialing, link changes seen) | TODO |
| OLD-10 | ERROR-018 | Sender pause/resume of a transfer; no hang or deadlock | TODO |
| OLD-11 | ERROR-015 | WS mesh transfer assembles files correctly across devices | TODO |
| OLD-12 | ERROR-009, 010, 011 | Composer: no blank band with the keyboard; voice-record gesture; focus overlay dismisses with one tap | TODO |
| OLD-13 | ERROR-002, 003, 004 (OPEN, old LAN probe) | Still reproducible on current builds? If not, mark OBSOLETE | TODO |
| OLD-14 | `docs/migration/ADAPTIVE-UI-PLAN.md` AD-1–AD-7 | Desktop UI scale, list-pane width, conversation in the detail pane, keyboard shortcuts, 580 dp bubble cap, Android rail + two panes at ≥ 600 dp, desktop keeps the open conversation across tabs | TODO |

### MIG-01 — Android install upgraded across an older release keeps its chats (ERROR-080, ADR-055)
- **Setup:** one phone, the oldest build you can still install (git tag `v1.0.0` or `v1.1.0`), same signing key as the
  current build so it installs over it.
- **Steps:**
  1. On the old build, pair with another device and exchange a few messages (a reply and an attachment if the build
     supports them).
  2. Install the current build **over** it (do not uninstall). Open Flash and open the same chat.
  3. Create a small group and send a group message (uses the v4 tables).
  4. Pair with a device and let it connect once (writes a DR1 route into the v5 `remembered_endpoints` table; see DR-01).
- **Pass:** old messages are all still there; no crash; `adb logcat` has no `A migration from` and no Room
  `IllegalStateException`; the group message sends; `Remembered route saved peer=` appears after step 4 (the v5 table
  exists and is writable). `FlashMigrations` now builds its statements from the shared list, so
  this is the one place the Android wrapper is exercised on a real database.
- **Status:** PARTIAL 2026-11-08 — the release key path is blocked (the phones held a debug-signed
  2.1.0 and the signed 2.2.0 was refused, `INSTALL_FAILED_UPDATE_INCOMPATIBLE`). A data-preserving
  **debug** 2.1.0 → 2.2.0 upgrade was run instead on both phones: `adb install -r` Success,
  versionName 2.1.0 → 2.2.0 / versionCode 4 → 5, `firstInstallTime` unchanged, all existing chats and
  pairings still visible, no `FATAL EXCEPTION`, Room migration error or `A migration from` line.
  The oldest-build/release-key upgrade and the new group/route steps remain owed. See the
  2026-11-08 Results log entry.

### MIG-02 — Desktop still opens its existing chat database (ERROR-080, ADR-055)
- **Setup:** a PC that already has chats, i.e. `%USERPROFILE%\.flash\chat\flash.db` exists.
- **Steps:** start the new desktop build over the existing state directory and open an old conversation.
- **Pass:** history is present and `%USERPROFILE%\.flash\desktop.log` has no Room/migration error and no fallback to an
  empty chat. (There is no older desktop file to upgrade, so this is a regression check, not an upgrade check.)
- **Status:** BLOCKED 2026-11-08 — needs a pre-existing desktop DB in a disposable Windows
  environment; the owner's real `~/.flash` must not be used and no Sandbox/VM is available. See
  `release-final-20261108T131525Z\desktop-report.md` and `candidate.md`.

## 4b. Discovery resilience plan (`docs/network/DISCOVERY-RESILIENCE-PLAN.md`, DR1)

### DR-01 — A paired peer reconnects after a restart with multicast blocked (DR1, ADR-047)
- **Setup:** the desktop plus one phone that are already paired, on the same Wi-Fi. Admin PowerShell on the desktop.
  Logs: phone `adb logcat -v time -s WS:I`, desktop `%USERPROFILE%\.flash\desktop.log` (copy before relaunch).
- **Steps:**
  1. With discovery working, let the two connect normally. Note who dialed: the lower device id dials first, and only
     the dialing side stores the route (an inbound session does not tell you the peer's listening port).
  2. Look for `Remembered route saved peer=<id> at <ip>:45822` on the dialing side. Do the same with an **unpaired**
     device: it must not produce that line.
  3. Break multicast on the desktop (admin PowerShell), one rule per direction. TCP 45822 stays open:
     `New-NetFirewallRule -DisplayName flash-dr1-in -Direction Inbound -Protocol UDP -LocalPort 5353,45823 -Action Block`
     `New-NetFirewallRule -DisplayName flash-dr1-out -Direction Outbound -Protocol UDP -RemotePort 5353,45823 -Action Block`
  4. Force-stop Flash on the phone and quit it on the desktop; start both again. Wait 30 s.
  5. Remove the rule: `Remove-NetFirewallRule -DisplayName flash-dr1-in,flash-dr1-out`.
- **Pass:**
  - After step 4 the peers show Connected without a Wi-Fi toggle. The dialing side's log has
    `Auto-connect dialing peer=<id> id=<id> at <ip>:45822` and `Auto-connect result peer=<id> success=true`, and has **no**
    `Discovered endpoints:` line naming that peer before it (discovery really was silent).
  - `Remembered routes: loaded 1 route(s) for 1 paired peer(s)` appears at startup.
  - The unpaired device never appears in a `Remembered route` line.
- **Also note (does not fail the test):** whether the peer showed Online/ring during the silent period. It should not:
  a remembered route is a dial hint and never makes a peer look present.
- **Source:** ADR-047, plan §3.3 A and §4 DR1. Unit coverage: `RememberedRoutesTest`, `JvmRouteObserverTest`,
  `RouteObserverTest`, `FlashJvmMigrationsTest`.
- **Status:** TODO

### DR-02 — A phone finds the desktop through the broadcast beacon when multicast is blocked (DR2, ADR-047)
- **Setup:** the desktop plus one phone on the same Wi-Fi (a /24, e.g. `192.168.1.x`), both on the DR2 build. Admin
  PowerShell on the desktop. Phone log: `adb logcat -v time -s MulticastTransport:I DISCOVERY:I`; desktop log
  `%USERPROFILE%\.flash\desktop.log` (copy before relaunch).
- **Steps:**
  1. Start both apps with no rules. In each log find the bind line
     `Broadcast beacon to <iface>=<a.b.c.255> ... (port 45823)`. The phone's Wi-Fi interface (`wlan0`) must show its
     subnet's `.255` address, **not** `none`.
  2. Block only **multicast sends** on the desktop (broadcast is not covered by this range). This also stops JmDNS, so
     the phone cannot learn the desktop by mDNS:
     `New-NetFirewallRule -DisplayName flash-dr2-out -Direction Outbound -Protocol UDP -RemoteAddress 224.0.0.0/4 -Action Block`
  3. Force-stop Flash on the phone and quit it on the desktop, then start both again. Wait 30 s.
  4. Optional: repeat step 3 with the phone's screen off for 2 minutes (some devices filter broadcast with the screen
     off: reported, unverified). Note the result; it does not fail the test.
  5. Remove the rule: `Remove-NetFirewallRule -DisplayName flash-dr2-out`.
- **Pass:**
  - Step 1: both logs have the bind line, and the phone's Wi-Fi interface has a real `.255` address.
  - After step 3 the phone's log has `MulticastTransport: Found <desktop name> at <desktop ip>:45822 via <iface>`
    (the desktop's multicast is blocked, so only the broadcast can have carried it), and **no** `DISCOVERY` line
    `Peer capabilities ... name=<desktop name>` (NSD resolving it) in that window: the control that the rule really
    silenced mDNS.
- **Also note:** whether the desktop found the phone (it should: the phone's multicast still reaches it), and whether
  the desktop's bind line lists adapters that are not the LAN (Hyper-V, VPN). DR5 filters those.
- **A FAIL means:** the bind line says `none` (address detection on Android: look at `getInterfaceAddresses()` prefix
  length, see the fallback in the factory), or the bind line is right and nothing arrives (the network or the phone
  drops broadcast: an OEM filter, or client isolation). Either is a new `ERROR-NNN`, and the second is a DR0 datum.
- **Source:** ADR-047, plan §3.3 B and §4 DR2. Unit coverage: `DirectedBroadcastTest`, `MulticastTransportTest`
  (broadcast cases), and the real-socket `JvmDirectedBroadcastSocketTest` (Windows JVM only).
- **Status:** TODO

### DR-03 — "Scan network" finds a peer that discovery cannot see (DR3, ADR-047)
- **Setup:** the desktop plus one phone on the same network, both on the DR3 build, both already paired. Best case: the
  desktop and a phone as **clients of a third phone's Wi-Fi hotspot** (hotspot clients cannot see each other's multicast).
  Otherwise the home Wi-Fi with multicast blocked on the desktop (admin PowerShell, this also stops JmDNS and the beacon):
  `New-NetFirewallRule -DisplayName flash-dr3-out -Direction Outbound -Protocol UDP -RemoteAddress 224.0.0.0/4 -Action Block`
  `New-NetFirewallRule -DisplayName flash-dr3-bcast -Direction Outbound -Protocol UDP -RemoteAddress 255.255.255.255,192.168.0.255,192.168.1.255 -Action Block`
  (adjust the broadcast address to the real subnet). Phone log: `adb logcat -v time -s WS:I`; desktop log
  `%USERPROFILE%\.flash\desktop.log` (copy before relaunch).
- **Steps:**
  1. Start both apps, wait 30 s. Nearby should show no device (the paired peer is Offline).
  2. On the phone open Nearby and tap **Scan network** (header text, or the pill in the empty panel). Watch the caption.
  3. Repeat on the desktop.
  4. Tap **Scan network** twice within 5 s: the second must do nothing visible ("Scanned a moment ago" or ignored).
  5. Leave both apps alone on the blocked network, **no live session**, for about 2 minutes without tapping anything.
  6. Optional: tap **Scan network** on a large network (a /16 such as `10.0.0.0/16`, if you have one) and read the caption.
  7. Remove the rules: `Remove-NetFirewallRule -DisplayName flash-dr3-out,flash-dr3-bcast`.
- **Pass:**
  - Step 2: the caption reads "Scanning this network… n%" then "Found 1 device to connect to."; the log has
    `Sweep started hosts=… manual=true` and `Sweep finished probed=… answered=1 hosts=<ip>`, then
    `Auto-connect dialing sweep hit at <ip>:45822 (subnet sweep)` and `Auto-connect result sweep hit <ip> success=true`;
    the peer becomes Connected without a Wi-Fi toggle. The log has **no** `Discovered endpoints:` line naming that peer before the hit.
  - Step 3: the same from the desktop.
  - Step 4: only one `Sweep started` line for the two taps.
  - Step 5: an automatic sweep runs once (`Sweep started … manual=false`, no caption result shown on screen) and
    **not again** for 10 minutes.
  - Step 6 (if run): the caption ends with "Only this device's part of a large network was checked."
- **Also note (does not fail the test):** how long a /24 scan takes (log timestamps), and whether the phone's screen-off
  state stops the automatic sweep from completing.
- **A FAIL means:** no `Sweep started` (the action is not wired, or `SweepPolicy` refused: read the caption reason);
  `Sweep finished` with 0 answered although the peer is reachable by TCP (the probe left by the wrong route: Android
  `LanRouteChooser`, ERROR-035; or the peer's server is on an ephemeral port, which DR1 covers); a hit that is dialed but
  never connects (planner rule 9 or `hasSessionAtHost`). Each is a new `ERROR-NNN`.
- **Also confirms (regression):** an ordinary connect on home Wi-Fi and on the hotspot still works, because
  `WsTransferClient`'s route logic moved to `LanRouteChooser` in the same change.
- **Source:** ADR-047 "DR3 implementation notes", plan §3.3 C and §4 DR3, `docs/ui/nearby-page.md` addendum. Unit coverage:
  `SubnetSweepPlanTest`, `SubnetSweeperTest`, `SweepPolicyTest`, `SweepControllerTest`, `TcpHostProbeTest`,
  `ConnectionPlannerTest` / `AutoConnectorTest` (rule 9), `FlashNearbyLogicTest`, `DesktopNearbyStateTest`.
- **Status:** TODO

### DR-04 — Desktop advertises only reachable adapters, and the quiet-network hint (DR5, ADR-047)
- **Setup:** a Windows desktop with at least one virtual adapter besides the real Wi-Fi/Ethernet (Hyper-V `vEthernet`,
  WSL, a VPN tunnel, VirtualBox/VMware host-only: `Get-NetAdapter` lists them). One paired phone on the same Wi-Fi. Both on
  the DR5 build. Desktop log `%USERPROFILE%\.flash\desktop.log` (copy before relaunch); phone log
  `adb logcat -v time -s WS:I MulticastTransport:I`.
- **Steps:**
  1. Start the desktop. Read the two bind lines in its log.
  2. Start the phone, wait 30 s. Confirm the phone finds the desktop and the desktop finds the phone.
  3. Hide the desktop from the phone's discovery: in admin PowerShell
     `New-NetFirewallRule -DisplayName flash-dr4-out -Direction Outbound -Protocol UDP -RemoteAddress 224.0.0.0/4,255.255.255.255 -Action Block`
     (adjust the subnet broadcast as in DR-03), then restart **both** apps so no session exists. Do not tap Scan network.
  4. Open Nearby on the **phone** and leave it on screen for 40 s. Then do the same on the desktop.
  5. Tap **Scan network** in the card; then, on a second try after the peer is Offline again, tap **Connect by IP**.
  6. While the card is showing, get the peer connected (step 5 does it) and watch the card.
  7. Remove the rule: `Remove-NetFirewallRule -DisplayName flash-dr4-out`.
  8. Optional: turn on Windows Mobile Hotspot on the desktop, join it from the phone, and check the phone still discovers the
     desktop (the hotspot adapter must count as real).
  9. Optional: put `include_virtual_adapters=true` in `%USERPROFILE%\.flash\settings.properties`, restart, and read the
     bind lines again.
- **Pass:**
  - Step 1: `Network adapters: using <the real adapter(s)>; skipped virtual/tunnel <the virtual ones>` appears for both
    `JmDNS` and `MulticastTransport`, and the phone's `Found <desktop> at <ip>` names the **real** LAN address, not a
    `172.x`/`10.x` Hyper-V or VPN address.
  - Step 2: also a `Discovery sources: jmdns=[…], multicast=[…]` line naming the peer under at least one source, and no
    further such line until something changes or 5 min pass.
  - Step 4: the card "Can't find your devices / This network may be hiding devices from Flash." is **absent** for the first
    ~30 s and present after it, on both hosts; before it appears the log shows `Discovery sources: jmdns=none, multicast=none`.
  - Step 5: *Scan network* reads "Scanning…" and the peer connects (as DR-03); *Connect by IP* opens the dialog.
  - Step 6: the card leaves by itself once a session is live, even though discovery still lists nothing.
  - Step 8 (if run): the desktop is still discovered over the hotspot.
  - Step 9 (if run): the bind line now lists the virtual adapters as used.
- **A FAIL means:** a virtual address still advertised (heuristic missed the adapter: record its name and description, and
  extend `VirtualAdapters`), the real adapter skipped (worse: record it the same way), the card showing while a session is
  live (the live-session term or the flag wiring), the card never showing (the 30 s timer or the flag), or the hotspot
  desktop not discovered (the hotspot exception). Each is a new `ERROR-NNN`.
- **Also note:** what the adapter names and descriptions actually were, so the heuristic list can be checked against a
  real machine.
- **Source:** ADR-047 "DR5 implementation notes", plan §3.3 E and §4 DR5, `docs/ui/nearby-page.md` addendum. Unit coverage:
  `VirtualAdaptersTest`, `CompositeDiscoveryTest` (source report), `DesktopSettingsStoreTest`, `FlashNearbyLogicTest`,
  `DesktopNearbyStateTest`.
- **Status:** TODO

## 4c. Group trust model (`docs/group/v0-threat-review.md`, ADR-044)

### GT-01 — Honest group flows still work after the V1a hardening (F-1, F-2, F-4, F-5)
- **Setup:** three devices A (creates the group), B and C, all paired with each other, on the V1a build; a fourth device D
  paired with A, B and C for step 6. At least one should be a phone, one the desktop. Phone log
  `adb logcat -v time -s CHAT:I` (V1a rejections are logged at warning level); desktop log
  `%USERPROFILE%\.flash\desktop.log`.
- **Steps:**
  1. A creates "Team" with B and C. Check all three show the group with three members and A as the only owner.
  2. B sends two messages; A and C receive them.
  3. Turn C's Wi-Fi off. A sends three messages and B sends two. Then B leaves the group.
  4. Turn C's Wi-Fi back on. Wait 30 s.
  5. On C, open the group. Then do the same on the desktop if it is a member.
  6. A adds D. Check D gets the group and its history.
  7. C sends a message to the group.
- **Pass:**
  - Step 4/5: C shows the five messages sent while it was away (history sync works: a push is accepted only for a request C
    itself sent), and C's member list shows B as no longer a member (the leave reached C through the reconciled `State`,
    which now carries tombstones).
  - Step 6: D shows the group name, the owner as A, and the earlier history (the bootstrap `State` plus one catch-up
    request to each member).
  - Step 7: A and D receive it; B does not (B left).
  - In none of the steps do the logs contain `Group SyncPush dropped`, `Group State ignored` or `Group Create ignored`, except
    at most one `Group Create ignored` when a `State` beat the `Create` in step 1 (harmless: the `State` created the group).
- **A FAIL means:** history missing on C or D after the wait (a legitimate push was dropped: check the `SyncPush dropped`
  line's `from=` against the peer the request went to, and whether the request/answer crossed a peer reconnect), a member
  that never appears (a `State` from a member this device did not yet know about was ignored; that is the documented
  limit, so note whether the owner was reachable), or the owner shown wrongly. Each is a new `ERROR-NNN`.
- **Also note:** how long C took to show the missed messages after Wi-Fi came back.
- **Source:** `docs/group/v0-threat-review.md` §8 V1a, ADR-044 "V0 findings". The attacks themselves (a paired non-member
  rewriting a group, a repeated roster id, an unsolicited push, an owner swap) cannot be staged from the UI and are covered by
  unit tests only: `RealFlashChatRepositoryTest` (`F-1`, `F-2`, `F-4`, `F-5` cases), `OutgoingSyncRequestTest`.
- **Status:** TODO

### GT-02 — Signed (v2) groups between real devices (ADR-044 V1)
- **Setup:** four devices on the V1 build (`gv=2`): A (creates the group, the owner), B, C and D, all paired with each other; at
  least one phone and the desktop. Optional fifth device E on the **previous** build for step 6. Phone log
  `adb logcat -v time -s CHAT:I` (v2 rejections are logged at warning level with a `SECURITY:` prefix); desktop log
  `%USERPROFILE%\.flash\desktop.log`. Every pair must have a live session before step 1 (a group made with an unconnected
  invitee is legacy by design).
- **Steps:**
  1. A creates "Signed" with B and C. Check all three show the group with three members and A as the only owner.
  2. B and C each send two messages. Check every device shows the four messages under the right names.
  3. Turn C's Wi-Fi off. A sends three messages and B sends two. Then B leaves. Turn C's Wi-Fi back on and wait 30 s.
  4. A adds D. Check D gets the group and its history.
  5. On B (the former member, or on C if B is gone from the UI), try to add a member to the group.
  6. *(Optional, needs E)* A creates "Mixed" with B and E.
- **Pass:**
  - Step 1: A's log has `Group v2 created: group=g2-...`; B's and C's logs have `Group v2 joined: group=g2-... owner=<A's id>`;
    no `Group Create` line for that group.
  - Step 2: no `SECURITY:` line on any device; names are the ones A's device gave B and C (the signed labels).
  - Step 3: C shows the five messages and B as no longer a member within about 30 s of reconnecting.
  - Step 4: D shows the group and the history **written by A and C**. D does **not** show B's messages: B left, and sync does not
    re-deliver a former member's messages (documented limit, `docs/security.md` section 8). That is a pass, not a failure.
  - Step 5: a clear failure ("Only the group owner can add members"), nothing sent.
  - Step 6: "Mixed" is created as a legacy group and E receives it as before; A's log has no `Group v2 created` for it.
  - In none of the steps do the logs contain `Group bundle ignored` (except `no-own-cert` for a bundle that does not concern
    that device), `SECURITY:` or `Group cert dropped`.
- **A FAIL means:** a member that never appears or a message that never arrives (look for `Group bundle ignored ... reason=` and
  `Group cert dropped ... reason=`; the reason names the rule: `subject-key-binding` means the receiver's pin for that device
  is not the key on the wire, i.e. a pairing or TOFU pin problem, not a group bug; `owner-not-paired` means the receiver is not
  paired with the owner); the group created as legacy when every device was connected (check that each invitee's session
  reported level 2: a stale build or a session that came up after the create); the desktop failing to sign or verify (its
  `PersistedFlashCrypto` key). Each is a new `ERROR-NNN`.
- **Also note:** how long B and C took to show the group after A created it; whether D's catch-up needed the 2 s backup push.
- **Source:** `docs/group/v1-signed-membership-plan.md` (D1 to D10), `docs/protocol.md` "v2 groups". The attacks themselves
  (forged charter, cert by a non-owner, key swap, unsigned or wrongly signed message, forged relay, replay, legacy frame for a
  `g2-` id, budget) cannot be staged from the UI and are covered by unit tests only: `SignedGroupsTest`,
  `GroupSignatureRulesTest`, `GroupBundleCodecTest`.
- **Status:** TODO

### GT-03 — Vouched members: two devices that never paired share a v2 group (ADR-044 V2)
- **Setup:** four devices on the V2 build (`gv=2`): A (the owner), B, C and D; at least one phone and the desktop. **A is paired with
  B, C and D; B, C and D are not paired with one another** (fresh installs, or unpair them: Nearby must offer "Pair" between B and C).
  Every device needs a live session with A before step 1 (a group made with an unconnected invitee is legacy by design). B and C must
  be discoverable on the same network. Phone log `adb logcat -v time -s CHAT:I` (V2 refusals are logged at warning level with a
  `SECURITY:` prefix, the vouching one as `SECURITY: vouch refused`); desktop log `%USERPROFILE%\.flash\desktop.log`.
- **Steps:**
  1. A creates "Wide" with B, C and D.
  2. On B open the group's member list. Do the same on C.
  3. B sends two messages, C sends two, D sends one. Check every device shows all five under the right names.
  4. Start a group **voice** call from A, then have B and C join. Check B and C hear each other, not only A.
  5. On B send a photo to the group. Then open a 1:1 chat with C and try to send C a file.
  6. On B tap **Verify** next to C. Complete the pairing on both sides. Then open the member list again.
  7. **Owner removes a member.** On A open the member list. Check which rows show **Remove**, tap it next to D, read the dialog and
     confirm. Then look at D's screen and have D try to send a message to the group.
  8. On C leave the group. On B check that C is no longer listed. Open the group on C and look at its screen.
  9. **Add D back.** On A use Add members and pick D. Check D's screen, then send a message from D.
  10. **Removed while offline.** Turn D's Wi-Fi off (or stop the desktop). On A remove D again and wait until A, B show D gone. Turn D's
      network back on, wait for it to reconnect to any member (no manual action on D), and look at D's screen.
  11. **Calls.** While D is out (after step 10), start a group voice call from B. Check whether D rings, and have D look for a Join
      banner.
- **Pass:**
  - Step 1: A's log has `Group v2 created: group=g2-...`; B, C and D each log `Group v2 joined: group=g2-... owner=<A's id>`; the
    group shows four members with A as the only owner.
  - Step 2: on B, C's row shows **"Added by <A's name> · not verified"** and a **Verify** action; A's and (if it is paired) any paired
    member's rows show neither. The label names the owner, not the member.
  - Step 3: all five messages arrive everywhere; the names are the ones A's device gave (signed labels); no `SECURITY:` line on any device.
  - Step 4: B and C are heard by each other (media legs between two devices that never paired).
  - Step 5: A receives the photo; **C and D do not** (a group attachment goes only to paired members: vouched members get no
    files). The 1:1 file to C is refused like for any unpaired peer until step 6. This is a pass, not a failure.
  - Step 6: after pairing, C's row on B no longer says "Added by" and has no Verify action; group messages still flow.
  - Step 7: A's sheet shows **Remove** on B, C and D but **not on A's own row**; B's and C's sheets show it on no row. The dialog is
    titled "Remove <D's name>?" and says D keeps what it already received. After confirming, D's row disappears from A's sheet at
    once and from B's and C's within seconds; A's log has `Group v2 member removed: group=g2-... member=<D's id>`; nothing D sends
    afterwards appears on A, B or C. **On D** the composer is replaced by "You were removed from this group / You can still read what you
    already received.", there are no voice or video buttons, and the menu has no Add members or Leave group; D's old messages are still
    readable; a message D managed to type before the notice appeared is not stored (no `PENDING` bubble that never clears).
  - Step 8: B's member list drops C (the leave tombstone, which also revokes C's vouch on B). On C the notice reads "You left this group".
  - Step 9: A's Add members offers D; D's composer comes back on its own, D's message reaches A, B and C, and B and C accept D again
    (no `SECURITY:` line on any device).
  - Step 10: D shows the removed notice within about a minute of reconnecting, with no action on D. Until it reconnects D still looks like
    a member: that is expected, write down how long it took. The only log line for a later replay is a warning
    `Group bundle ignored: group=g2-... reason=local-not-member`, at most one per reconnect.
  - Step 11: D does not ring and has no Join banner; a stale Join tap on D leads to no call leg.
  - The logs contain no `SECURITY: vouch refused` (that line means the owner's cert clashed with a paired pin or another group's vouch).
- **A FAIL means:** C's messages never reach B (or the reverse): check that each device has a session with the other (a vouch only
  installs the pin; the planner still has to dial, and ECO dials only neighbours), that the roster arrived (`Group v2 joined`), and
  whether the peer's live key equals the cert key (a stale or reinstalled member: the owner must re-issue the cert); B shows C with
  no label (the row was treated as paired: check the pair state) or with a label but no Verify action; a file that reaches a vouched member
  (a gate bug, serious); group call legs missing between B and C; a removed member still being accepted; **Remove** shown to a
  member, missing on the owner's sheet, or offered on the owner's own row (`canRemoveMembers` / `canRemove`); the removed row still
  listed in the owner's open sheet after confirming (the roster did not re-emit); D still shows a live composer after the removal; D
  never learns of a removal made while it was offline; D rings or joins a group call while out; a message D sent while out stays `PENDING`
  on D. Each is a new
  `ERROR-NNN`.
- **Also note:** how long B took to reach C after the group was created (dial time between two never-paired devices), which mode each
  device was in (STANDARD, BOOST, ECO), and whether B and C were discovered before step 3 or only after. what D's own screen shows after the
  removal, and whether D's device learned of it at once or only when it next reconnected (step 10).
- **Source:** `docs/group/v2-vouched-trust-plan.md`, ADR-044 "V2 built", `docs/security.md` section 9. The attacks themselves (a first-use
  pin squatting a member's id, a paired-key conflict, a second owner vouching a different key, an impersonated session key, a cert
  from a non-owner, removal revoking the vouch) cannot be staged from the UI and are covered by unit tests only: `SignedGroupsTest`
  (V2 cases), `TrustStoreGroupVouchingTest` (desktop), the `core:security` vouching tests, `CallCoordinatorSecurityTest`.
- **Status:** TODO

## 4d. Session ceiling and dial budget (ADR-057, `docs/network/PRESENCE-CONNECTIONS-PLAN.md` "Session ceiling")

### SC-01 — A phone holds a 20-member group's sessions (ceiling 24)
- **Setup:** PC with `./gradlew :core:engine:peerFarm --args="--count=20 --minutes=10"` (see `PC0-RUNBOOK.md` for the Gradle
  environment and the one-network rule), one phone on this build in STANDARD, screen on, same Wi-Fi. Phone log via
  `tools/pc0/phone-baseline.ps1`.
- **Steps:** start the farm, wait 2 minutes, count live sessions on the phone (the Nearby/status screen or `activeSessions`
  lines in the log). Then switch the phone to BOOST and to ECO for 1 minute each.
- **Pass:** 20 sessions up in STANDARD and BOOST; **zero** `session cap reached` lines; in ECO the phone still holds the
  inbound sessions (it never refuses one) and dials only its neighbours.
- **Source:** ADR-057. **Status:** TODO

### SC-02 — Above the ceiling: refuses only the excess, and a crowd does not starve contacts the phone dials itself
- **Setup:** as SC-01 with `--count=30`, plus a second real phone paired with the first (both on this build).
- **Steps:** start the farm, wait 3 minutes, note the sessions on phone 1. Open Nearby on phone 1, then close it.
- **Pass:** phone 1 holds at most 24 sessions; `session cap reached` appears only for peers above that; with Nearby closed the
  dial filter log shows the budget in use (`Dial filter` lines, added with this change). **Expected gap, not a failure:**
  farm peers dial *in* first-come, so the paired phone may be refused if the farm fills all 24 first; record what happened.
  If it does, that is the trigger for priority admission (ADR-057, Revisit when).
- **Source:** ADR-057. **Status:** TODO

## 4e. Audit fixes of 2026-09-30 (`docs/audit/2026-09-28-architectural-audit-and-tasks.md` section 7)

Three small fixes with unit tests, and a CI change. Only the first needs a device.

### AUD-01 — A stopped engine is no longer advertised, and a Wi-Fi reconnect leaves one registration (audit 3.7, ERROR-073)
- **Setup:** one phone with the new build, and a second device that can browse `_flash-transfer._tcp` (the PC0 farm,
  `:core:engine:peerFarm`, or a desktop Flash). Both on the same Wi-Fi.
- **Steps:**
  1. Start Flash on the phone. Browse `_flash-transfer._tcp` from the second device: exactly **one** "Flash <phone>" entry.
  2. Turn the phone's Wi-Fi off and on **three times** (each time wait until it is connected again). Browse again after each.
  3. Stop the engine (Stop in the notification), wait 30 s and browse again. Repeat with a swipe-away from recents.
  4. `adb logcat` on the phone during steps 2-3, filtered for the NSD transport (`Advertisement is down`, `re-registering NSD advertisement`).
- **Pass:** one entry after step 1 and after every reconnect in step 2 (never two entries for the same phone, even briefly
  once the mDNS cache expires); **no** entry 30 s after step 3, and no dial to the phone gets `Connection refused` afterwards
  (grep the farm log for `Auto-connect`). No repeating "Unable to unregister" warnings in logcat.
- **Fail:** a second entry appears after a reconnect, or the phone is still advertised after the engine stopped. Then the leak
  is somewhere else: record a new ERROR and keep ERROR-073 OPEN.
- **Source:** ERROR-073 (update 2026-09-30), audit section 7, `NsdTransportLogicTest` (3 new tests). Related: OLD-02.
- **Status:** TODO

### AUD-02 — Sending to a group moves the thread to the top of the chat list (audit 3.6)
- **Setup:** an existing group with at least one other member; a second 1:1 chat that has a newer message than the group.
- **Steps:** open the chats list (the group sits below the 1:1 chat), open the group, send a text, go back to the list.
- **Pass:** the group is now first. Its name and member count are unchanged. (An archived group also un-archives.)
- **Source:** audit 3.6; `RealFlashChatRepositoryTest` (`group text ...`, 2 tests).
- **Status:** TODO

### AUD-03 — Linux CI is green (audit section 7, "CI on Linux")
- **Setup:** push `dev` (or run the workflow manually) and read the GitHub Actions run.
- **Pass:** `:core:engine:allTests` and `:desktop:allTests` pass on ubuntu. **Expected remaining failure:** the 3
  `DesktopMediaDevicesTest` cases (undiagnosed, probably the WebRTC natives): if only those fail, record them as a new
  ERROR and mark this test PASS for the DPAPI part.
- **Not verifiable locally:** this machine is Windows, and DPAPI works here. The fix was proven only by simulating a failing
  DPAPI vault.
- **Source:** audit section 7; `FixtureIdentityVaultTest`, `TestIdentityVaultTest`.
- **Status:** TODO

## 4f. Push-to-talk on desktop (ADR-058, `docs/ui/ptt-session-overlay.md` Addendum A)

What exists: one `PttSessionEngine` for Android and desktop, `DesktopEngine` wiring, the shared session card, a mic button,
`Ctrl+Shift+T`, `Esc`. What has been run: unit tests and two real `DesktopEngine`s with **fake** audio devices
(`DesktopEnginePttTest`), and a Skia render test of the card. No sound has crossed a real wire.

### PTTD-01 — Desktop <-> phone push-to-talk, both directions, on the LAN (ADR-058)
- **Setup:** one Windows desktop build and one Android phone (build from this commit), paired, on the same Wi-Fi; speakers and a
  microphone on the PC.
- **Steps:** (1) on the desktop click the mic button in the rail (or press `Ctrl+Shift+T`) and speak a sentence for ~5 s; (2) stop
  with the card's Stop; (3) on the phone start PTT (hardware key or the app's control) and speak; (4) the desktop should show
  "Listening - <phone name>" and play it; (5) leave with Leave; (6) repeat with both sides pressing at once.
- **Pass:** the phone hears (1) intelligibly within about a second, the desktop hears (3); the card shows the right role, a running
  clock and an `ms` figure; Stop/Leave end the session on both sides (`PTT_SESS` log lines on both: `Talking`/`Listening`, then
  the stop); with presses within ~1 s of each other exactly one side ends up Talking (the lower device id wins inside the 1.5 s collision window, `PttFloorMachine`).
- **Also look for:** `PTT frame dropped` or `PTT control dropped: no session` in `~/.flash/desktop.log`; clipped first words
  (PTTD-04).
- **Source:** ADR-058; `DesktopEnginePttTest` covers the wiring with fakes only.
- **Status:** TODO

### PTTD-02 — Audio formats on other hardware (16 kHz / 8 kHz; USB headset; Linux later)
- **Setup:** repeat PTTD-01 (desktop side only) with (a) a USB headset as default device, (b) a Bluetooth headset, (c) a PC whose
  default microphone does not support 16 kHz, (d) a LOW performance mode session (8 kHz / 60 ms).
- **Pass:** each either works or degrades with a **logged** rate (`PTT_SESS ... rate=`), never silence or a crash; the phone hears
  the desktop in (d) at the LOW profile. Record what failed in `logs/experiments.md` (EXP-018's follow-up).
- **Source:** ADR-058; EXP-018 (one machine only).
- **Status:** TODO

### PTTD-03 — Windows microphone privacy switch: silent capture
- **Setup:** Windows Settings > Privacy & security > Microphone > "Let desktop apps access your microphone" = Off.
- **Steps:** press talk on the desktop and speak.
- **Pass (desired):** the user is told. **Expected today: FAIL** - the engine opens the line, reads zeros and sends silence without any
  message, because `DesktopEngine` passes `hasMicPermission = { true }` and the capture cannot distinguish silence from a muted
  mic. If it fails as expected, record it as an `ERROR-NNN` (design: detect N seconds of all-zero capture and raise a notice).
- **Source:** ADR-058 consequences; UI-051 Addendum A "No permission step".
- **Status:** TODO

### PTTD-04 — Cold-open latency: are the first words clipped?
- **Setup:** fresh desktop launch, phone listening.
- **Steps:** first press of the session, say a word immediately; repeat after the first session has ended.
- **Pass:** the phone hears the first word in both cases. **If clipped:** measure the gap (Start frame to first audible audio) and
  build the pre-warm described in EXP-018 (open the line once at startup, or keep it warm while a peer is paired and online).
- **Source:** EXP-018 (about 1.0 s cold, about 0.23 s warm on one machine); `JvmPttCapture` (capture opens on the press and packets are
  enabled only after the Start frame is sent, so speech before the line is live is simply not captured).
- **Status:** TODO

### PTTD-05 — Android PTT after the engine re-shape
- **Setup:** two Android phones (a rugged handset with a hardware PTT key if available), paired, same LAN.
- **Steps:** talk and listen both ways; hardware press toggle; Stop from the card; Stop/Leave from the notification; press during a
  call and during a voice-note recording; screen off for 60 s mid-session.
- **Pass:** everything ADR-032's device gate asked for still works; `PttCapture`/`PttPlayout` now sit behind `PttAudioPlatform` and
  the clock is `pttElapsedRealtimeMs()` (same `SystemClock.elapsedRealtime()`), so behaviour should be identical. **Android PTT has
  never passed its own gate** (ADR-032), so a failure here may be old, not new: compare with `git stash`/the parent commit
  `b1d6236` before calling it a regression.
- **Source:** ADR-058 consequences; commit `c8a9aa3`.
- **Status:** TODO

### PTTD-06 — A call and push-to-talk never share the desktop microphone
- **Setup:** desktop paired with a phone.
- **Steps:** (1) start a PTT session on the desktop, then start a call from the phone or the desktop; (2) during a call press the mic
  button / `Ctrl+Shift+T`; (3) while a PTT session is live, have the phone place a call to the desktop.
- **Pass:** (1) the PTT session ends when the call becomes active and the card disappears; (2) the press is refused with the
  snackbar "Call in progress - PTT unavailable" and no capture opens; (3) the call screen paints above the card and the call has
  working audio (the microphone was released).
- **Source:** ADR-032 mutual exclusion; `DesktopEngine` (`isCallActive`, `onCallStarted` collector).
- **Status:** TODO

### PTTD-07 — Card, button and hotkey look and behave right on the desktop (UI-051 Addendum A)
- **Setup:** Windows at 100 %, 125 % and 150 % scale, window at 640x480 dp (compact layout) and wide (rail), dark and light theme,
  the desktop UI-scale setting at its extremes (ADAPTIVE-UI-PLAN AD-1).
- **Steps:** find the mic button (rail footer when wide; floating above the bottom nav on a tab root when narrow); open a session;
  press `Esc` (Stop/Leave); press `Ctrl+Shift+T` with focus in the message composer; click behind the card; keyboard-Tab to the
  button; start a session from a phone and watch the card and the snackbar notices ("<name> stopped talking").
- **Pass:** the button is reachable and not clipped in both layouts; the card is centred and readable at every scale; `Esc` ends the
  session first (before closing a pane); `Ctrl+Shift+T` works from the composer; a click behind the card hits nothing; the button is
  announced "Push to talk" / "Stop talking" by a screen reader. **Known gap:** the button is pointer/hotkey only (no keyboard focus
  stop) - if Tab should reach it, raise it as a follow-up.
- **Source:** UI-051 Addendum A; `PttSessionOverlayRenderTest` proves only that the card draws and Stop reaches the engine.
- **Status:** TODO

## 4g. Chat and group sync audit (`docs/audit/2026-09-28-chat-group-sync-audit-and-plan.md`, 2026-09-30)

Built and unit-tested (SignedGroupsTest, RealFlashChatRepositoryTest, two-real-engine desktop tests, UI math tests); each fix was
mutation-checked. **Nothing here has crossed a real network between real devices.** Two phones and the Windows desktop are
enough for everything below. Keep `adb logcat` running on the phones; "tick" means the marks under your own message.

### CGS-01 — A desktop that comes back online learns its groups and catches up (audit area 2, commit `cd3ca0a1`)
- **Setup:** a v2 group of the desktop and one phone (A). Desktop and phone on the same Wi-Fi.
- **Steps:**
  1. Close the desktop app. On phone A send two messages to the group.
  2. Start the desktop app and wait for phone A to show "Connected" in Nearby.
  3. Open the group on the desktop.
- **Pass:** within about 10 s of the session coming up, the desktop shows the group and **both** messages. Before the fix it
  showed nothing until a new message arrived. Phone A's two messages end on "Delivered" (two ticks) without resending.
- **Source:** `DesktopEngineGroupSessionUpTest`, the desktop session-up edges.
- **Status:** TODO

### CGS-02 — A group message the receiver dropped is retried within seconds, not after a minute (commits `cd3ca0a1`, `031b6ab4`)
- **Setup:** group with a phone A and a phone B, where B does not know the group yet when A's message arrives (a fresh
  install of B, or B removed from the group and re-added).
- **Steps:** A sends one group message while B is connected but has not learned the group yet. Watch A's tick and B's chat.
- **Pass:** B shows the message **within about 10 s** of learning the group (logcat on A: outbox resends at roughly 1, 2, 4 s,
  never a 60 s gap). A's tick turns to Delivered.
- **Fail:** B shows it only after about a minute.
- **Source:** `RealFlashChatRepositoryTest` (group resend ladder; two writes inside one backoff window).
- **Status:** TODO

### CGS-03 — Read ticks in a group (audit area 1, commit `b9b43ece`)
- **Setup:** a group of three devices: sender S and readers R1, R2 (two phones and the desktop in any roles).
- **Steps:**
  1. S sends a message. Keep R1 and R2 on the chats list (not inside the group).
  2. Open the group on R1 only. Look at S.
  3. Open the group on R2. Look at S.
  4. Remove R2 from the group (owner), send another message, read it on R1 only.
- **Pass:** after step 1: S shows Delivered (two grey ticks). After step 2: **still Delivered**. After step 3: Read (ticks take
  the read colour). After step 4: Read as soon as R1 reads (a removed member does not hold it back).
- **Fail:** the message reads Read after only R1 opened it, or never reaches Read.
- **Source:** 7 `SignedGroupsTest` read-cursor cases, `ReadCursorDao`.
- **Status:** TODO

### CGS-04 — A member that catches up tells the author (audit area 3, commit `c31b30cd`)
- **Setup:** a v2 group of S, member M and member L. S and M connected; L powered off (or Flash stopped).
- **Steps:** S sends a message, M receives it. Start L. Wait for L to catch up from M or S.
- **Pass:** L shows the message; S's message ends on **Delivered** (all members), not stuck on a single tick. Message Info
  (CGS-06) lists L under "Delivered" for that message.
- **Source:** `SignedGroupsTest` (relay receipt, the author records a SyncAck, a receipt for a direct message is ignored).
- **Status:** TODO

### CGS-05 — A late member sees a label for an earlier photo or voice note, not an empty bubble (audit area 2, commit `4e843cd9`)
- **Setup:** a **legacy** group (created before v2 groups) of S and M; a third device N not yet in it.
- **Steps:** S sends a photo, a video, a file and a voice note. Add N to the group. Open the group on N.
- **Pass:** N shows one line per item: `[Photo] name`, `[Video] name`, `[File] name`, `[Voice message]`; **no empty bubbles** and no
  raw `vmsg:` text. No file bytes are fetched (attachments of earlier messages are not shared; FO-04 is postponed).
- **Source:** `SignedGroupsTest` catch-up label case.
- **Status:** TODO

### CGS-06 — Message Info sheet (UI-051, commit `5060ac82`)
- **Setup:** a group of S, R1, R2 (R2 offline or off Wi-Fi) and a 1:1 chat.
- **Steps:**
  1. In the group, S sends a message. With R1 having read it and R2 offline, long-press the message (Android) or right-click
     (desktop) and choose **Message Info**. Also tap the ticks under the message.
  2. Bring R2 online, and watch the open sheet.
  3. Remove R2 from the group before it received a later message; open Message Info for that message.
  4. Long-press a **received** message and a call row; open a 1:1 message you sent.
- **Pass:** step 1: title "Message info", R1 under Read, R2 under "Waiting for device to connect"; step 2: R2 moves to
  Delivered **while the sheet is open**, with a time; step 3: R2 reads "No longer in the group"; step 4: a received message and
  a call row have no Message Info entry; the 1:1 sheet shows a single recipient. TalkBack reads each row sensibly.
- **Source:** `MessageInfoBuilderTest`, `FlashMessageInfoMathTest`, SignedGroupsTest message-info cases, `docs/ui/message-info.md`.
- **Status:** TODO

### CGS-07 — Catch-up banner (UI-052)
- **Setup:** a v2 group with at least 10 messages of history; a device D that was away (Flash stopped) while they were sent.
- **Steps:** start D with the group open and watch the top of the conversation as history arrives. Then leave it alone for 5 s.
  Repeat once with "Remove animations" (Android) turned on.
- **Pass:** a strip "Catching up on earlier messages · N" appears under the header when the first earlier message arrives, N
  counts up, a thin line sweeps left to right (static with reduced motion), and the strip **disappears about 3 s after the last
  message**. It never appears in a direct chat, and never for a live message sent while you are looking at the group.
- **Fail:** the strip stays forever, flickers away mid-catch-up, or shows for a normal incoming message.
- **Source:** `SignedGroupsTest` catch-up banner cases, `FlashGroupSyncMathTest`, `docs/ui/group-ui.md` UI-052.
- **Status:** TODO

### DNAME-01 — Renaming the desktop shows everywhere on the desktop (audit area 5, commit `3156e400`)
- **Setup:** the Windows desktop app with a paired phone connected.
- **Steps:** Settings → rename this device. Look at Settings, the sidebar avatar/initials and the Nearby header. Start a new
  pairing with another device straight away. Create a **new** group and send a message in it.
- **Pass:** all three places change at once without restarting; the other device's pairing request shows the **new** name;
  the new group and its message carry the new name. Restart the desktop: the name is unchanged.
- **Known limit (not a failure):** a peer that stays connected keeps the old name until it reconnects; an existing v2 group
  keeps the name signed into its roster.
- **Source:** `DesktopEngineRenameTest`, pairing and signed-groups rename tests.
- **Status:** TODO

### DNAME-02 — The phone sees the new desktop name after a reconnect (audit area 5)
- **Setup:** as DNAME-01, phone A paired with the desktop.
- **Steps:** rename the desktop. Turn the desktop's Wi-Fi off and on (or restart the app). Look at phone A's chat list, the
  chat header and Nearby; also a **legacy** group the desktop belongs to.
- **Pass:** after the reconnect the phone shows the new name in all three and in the legacy group's member list.
- **Source:** `DesktopEngineRenameTest` (transport hello), `SignedGroupsTest` (legacy group row renamed).
- **Status:** TODO

## 4h. Network switch & stale route recovery (ERROR-085, 2026-09-30)

### NET-SW-01 — Automatic reconnection after switching from mobile hotspot to home Wi-Fi (ERROR-085)
- **Setup:** two phones A and B. Phone A connects to a mobile hotspot (e.g. Infinix `10.13.65.x`). Both phones are on the hotspot
  and have established connection or exchanged presence tips/routes.
- **Steps:**
  1. Turn off the hotspot. Connect both phones A and B to a home Wi-Fi network (`192.168.1.x`).
  2. Leave Flash open in the foreground on both phones.
  3. Watch logcat (`adb logcat -v time -s WS:I CHAT:I`).
  4. Send a 1:1 chat message from phone A to phone B.
- **Pass:**
  - Phone A and B discover each other at their new `192.168.1.x` addresses within 5–10 s of joining the Wi-Fi network.
  - The failed dial to the old `10.13.65.x` endpoint does NOT suppress dialing the new `192.168.1.x` endpoint.
  - No need to force-stop or restart either app.
  - The 1:1 chat message delivers immediately with single/double ticks without getting stuck in outbox.
- **Fail:** phones stay Offline or report "Failed to dispatch chat wireFrame: no active session" until force stopped.
- **Also (follow-up fix, 2026-09-30):** while discovery still lists the old `10.13.65.x` address for the peer (it ages out after
  ~30 s) and a presence tip or remembered route offers the new `192.168.1.x` one, the **second** endpoint is now dialed as soon
  as the first is suppressed, not after the old address disappears. Expect Phone A's log to show a dial to each address,
  each at most once per 15 s, and never two dials to the same peer at once.
- **Source:** ERROR-085; `ConnectionPlannerTest` endpoint-aware suppression and urgent-dial tests, and the multi-endpoint tests
  (`a second endpoint of the same peer is dialed while the first is suppressed` and three more);
  `AutoConnectorTest.ensureSession tries a peer's second endpoint when the first one just failed`.
- **Status:** TODO

## 4i. Group call end and recovery (ERROR-086, audit 2026-09-30)

These check the ERROR-086 fix, **implemented and unit-tested 2026-09-30 (not yet on a device)**: `FlashGroupCallEndTest` (20),
`CallCoordinatorGroupEndTest` (3) and `FlashCallBusyPeersTest` (5) cover the state machine, but not the real `PeerConnection`,
camera, audio or foreground service, which is what these tests are for. Run them on at least one Windows desktop and two Android
phones. Logs: `~/.flash/desktop.log` on Windows, `adb logcat -v time -s GROUP_CALL:I` on Android.

### GCALL-01 — Being left alone in a group call does not trap you in it (ERROR-086 root cause)
- **Setup:** desktop D and phones A, B in one group; start a **video** group call from D; A and B join.
- **Steps:** A and B hang up. On D wait **40 s** (past the 30 s grace), then press hang-up. Then start a new 1:1 call from D to A.
- **Pass:** at about 30 s D's call ends by itself (log `Grace timeout expired…` followed by the call screen showing ended and
  going away); the camera light goes off; the new call rings on A. Repeat with a phone as the one left alone: the Android call
  notification disappears and chat to a peer that was not in the call connects within ~10 s (auto-connect is back).
- **Fail:** the call screen stays, hang-up does nothing, or the new call is refused, i.e. the ERROR-086 symptom.
- **Also check:** the log shows `Grace timeout expired with no peers; ending group call …` then `Group call … ending
  reason=NORMAL`, and on Android the call notification goes away (the foreground service stops).
- **Source:** ERROR-086; `FlashGroupCallEndTest.theSoloGraceTimerEndsTheCallInsteadOfCancellingItself` and
  `hangUpEndsAnActiveCallOnceAndIsIdempotent` (mutation-checked).
- **Status:** TODO

### GCALL-02 — A peer rejoining inside the grace window keeps the call (ERROR-086 (b))
- **Setup:** as GCALL-01 with only D and A in the call.
- **Steps:** A hangs up; after ~25 s A rejoins from the group's call banner.
- **Pass:** D's call does **not** end at the 30 s mark; A's video and audio are back within a few seconds; the call continues
  for at least another minute. If A's rejoin never connects, D's call still ends by itself within ~40 s of the rejoin attempt
  (it is not held open forever).
- **Source:** ERROR-086 (b); the desktop log of call `0596ebc3` (rejoin at +27 s, grace timeout at +30 s);
  `aPeerRejoiningInsideTheGraceWindowKeepsTheCall`, `aRejoinThatNeverConnectsDoesNotKeepTheCallForever`.
- **Status:** TODO

### GCALL-03 — Invitees stop ringing (ERROR-086 (c))
- **Setup:** phones A, B and desktop D in one group.
- **Steps:** (1) D starts a group call and hangs up after 5 s before anyone answers. (2) D starts again and nobody answers for 60 s.
- **Pass:** in (1) A and B stop ringing within ~2 s of D's hang-up; in (2) D's call ends with "No answer" after about 30 s
  (log `No members answered outgoing group call … in 30s`), A and B stop ringing at that moment (they receive D's GroupHangup)
  or at their own 45 s ring timeout (`Incoming group call … was not answered in 45s; stopping the ring`), and no call screen is
  left behind. Also: if A and B both decline, D's call ends at once with "Declined".
- **Source:** ERROR-086 (c); `theCallerHangingUpStopsTheRingOfAnInvitee`, `anOutgoingCallNobodyAnswersEndsAndTellsTheInvitees`,
  `everyInviteeDecliningEndsTheOutgoingCallAtOnce`.
- **Status:** TODO

### GCALL-04 — Members who never join are not shown as connecting forever (ERROR-086 (d))
- **Setup:** a group of 5 where only 3 devices are online.
- **Steps:** a joiner (or accepter) builds a connection to **every** group member, because it has no list of who is in the call,
  so right after joining, offline members appear as connecting tiles. Start a video group call, have 2 online members join, and
  watch the participant grid and the `CALL_DIAG … legs=[…]` line for ~30 s.
- **Pass:** within about 15-20 s the offline members' tiles change from connecting to **Invited** (log `Leg … gave no sign of
  life in 15s; not in the call, back to invited`); they stop counting toward the call's size (a 6th member can still join a
  voice call of 12) and stop using a PeerConnection. If one of them then joins, it is brought back within ~4 s (its presence
  frame) and connects. A member who **left** is never brought back by a stale presence frame.
- **Fail:** a never-joined member stays "connecting" for the whole call, or a member who joined late is never connected.
- **Design note:** the audit first proposed "legs only for members that sent a join". That was rejected (a joiner with the
  higher id would wait for an offer that never comes); the leg is pruned instead.
- **Source:** ERROR-086 (d); the three `CONNECTING#1` legs in `~/.flash/desktop.log` for call `0596ebc3`;
  `aMemberWhoNeverAnswersIsGivenUpOnAndShownAsInvited`, `aPresenceFrameBringsAGivenUpLegBack`,
  `aStalePresenceFrameDoesNotUndoAHangup`, `aGivenUpLegNoLongerFillsTheCall`.
- **Status:** TODO

### GCALL-05 — A leg whose Wi-Fi blips comes back without rejoining (ERROR-086 (e))
- **Setup:** a 3-way video group call.
- **Steps:** on one phone toggle Wi-Fi off for 5 s and back on (or walk out of range briefly).
- **Pass:** that phone's tiles recover within ~15 s on every device without anyone pressing anything; the log on the higher-id
  device of the pair shows `Leg … failed; rebuilding (1/3)` (only the offerer rebuilds; after 3 tries `giving up after 3
  rebuilds`); no device ends up alone in a call it cannot close (GCALL-01). Short blips that ICE heals on its own need no rebuild.
- **Source:** ERROR-086 (e); log line `Leg a6400328… pc#2 ice=Disconnected` with no rebuild.
- **Status:** TODO

### GCALL-06 — A call in ECO mode keeps its participants' sessions (ERROR-086 (k))
- **Setup:** three devices in **ECO** connection mode (Settings), one being a phone with the screen on, all in one group; a voice
  group call that lasts longer than ECO's 10-minute idle-park rule.
- **Steps:** start the call, leave it running 12 minutes without typing anything; then hang up and wait ~11 more minutes.
- **Pass:** during the call no `Link park requested peer=<a participant>` / `Link parked peer=<a participant>` appears for a
  participant of the call; once the call has ended and the session has been idle 10 minutes, parking of those sessions resumes
  as before. Before the fix the participants were not protected (the call's `peerId` is the group id) and only the chatter of the
  call frames kept them alive.
- **Source:** ERROR-086 (k); `FlashCallBusyPeersTest` (the rule), Android `DiscoveryEngineHolder`, `Flash.kt`, `DesktopEngine`.
- **Status:** TODO

### GCALL-07 — Joining a call that ended while you were joining does not hang (ERROR-086 (f))
- **Setup:** a group with D and A in a call; a third device B has the group's call banner.
- **Steps:** on B press join, and immediately after D and A hang up (or turn A's and D's Wi-Fi off) before B connects to anyone.
- **Pass:** B's call screen leaves "Connecting…" and ends with a failure message within ~45 s (log `Group call … did not connect
  to anyone in 45s; ending`), the camera/microphone indicators go off, and B can start or join another call. A call that is
  merely slow (a peer that is answering) is given more time, up to ~40 s per connection attempt.
- **Source:** ERROR-086 (f); `aJoinerThatConnectsToNobodyGivesUp`, `aJoinerWithALegThatIsAnsweringIsGivenTimeToConnect`,
  `aLegThatAnswersButNeverConnectsIsWaitedForOnlyAWhile`.
- **Status:** TODO

## 4j. Unread state and calls from unpaired members (ERROR-087 / ERROR-088, audit 2026-10-01)

Both defects were **fixed in code on 2026-10-01 and unit-tested, none of it device-verified** (ERROR-087 / ADR-062, ERROR-088 / ADR-061;
both ERRORs stay OPEN until these pass). Run the tests below on a build that contains the fixes. The text of each test keeps the
pre-fix behaviour it was written against as "Pre-fix", so a FAIL can be told apart from the old defect. The unit proof is
`ConversationReadStateTest` and `ConversationRowReadStateJvmTest` (unread), `CallCoordinatorGroupReachTest`, `FlashGroupCallReachTest`
and `SignedGroupsTest` (calls); a unit test cannot show how often the phones hit the race, so a device PASS is the evidence.

### UNREAD-01 — Leaving a chat never leaves it unread (ERROR-087 A)
- **Setup:** two devices paired, a direct chat with at least 3 messages received from the peer. A also with one more chat open on
  neither side.
- **Steps:** on A open the chat, have B send 1 message while A is looking at it, then leave with the **on-screen back arrow**, look at
  the list; repeat 10 times, sometimes leaving at once after the message lands, sometimes after 10 s; also send a message from A while
  the chat is open and leave.
- **Pass:** the list never shows a badge for that chat after leaving; the badge is absent in all 10 rounds.
- **Also check:** `adb logcat` has no cursor write failing; after each round the chat's row keeps its pin / mute (see `UNREAD-02`).
  Leave it with the system back gesture in some rounds too (`UNREAD-03`).
- **Pre-fix:** the inbound text reset the cursor to NULL, so every message ever received counted as unread.
- **Source:** ERROR-087 (A); fixed 2026-10-01 (ADR-062); unit proof `ConversationReadStateTest`, `ConversationRowReadStateJvmTest`.
- **Status:** TODO

### UNREAD-02 — A new message while the list is showing counts as one, and keeps pin and mute (ERROR-087 A)
- **Setup:** direct chat with 5 messages from the peer, all read; pin the chat and mute it.
- **Steps:** stay on the chat list; the peer sends 1 message.
- **Pass:** the badge shows **1** (not 6), and the chat is still pinned and still muted. Then repeat with the chat archived: the rule is
  now decided (ADR-062): an incoming message **unarchives** the chat, pin and mute stay. Confirm that is what the owner wants on a phone.
- **Pre-fix:** the badge showed the number of all messages ever received from that peer, and the pin / mute were reset.
- **Source:** ERROR-087 (A): the real-Room test showed unread 3 where 1 is right and `pinned`/`muted`/`archived` back to false.
- **Status:** TODO

### UNREAD-03 — Leaving with the system back gesture closes the thread (ERROR-087 B)
- **Setup:** an Android phone in single-pane layout (not a tablet), a direct chat with a peer.
- **Steps:** open the chat, leave it with the **system back gesture / button**; the peer sends a message.
- **Pass:** the chat shows an unread badge of 1 and the notification appears; the **peer's** copy of the message stays at
  Delivered (not Read) until the owner opens the chat. Repeat after leaving by switching tab. (Pressing Home is `UNREAD-05`.)
- **Pre-fix (code reading):** no badge and the sender saw Read at once, because the gesture never called `closeConversation()`.
- **Source:** ERROR-087 (B); fixed 2026-10-01: `MainActivity.kt` closes the conversation when the nav entry leaves `Conversation`.
- **Status:** TODO

### UNREAD-04 — A legacy group's rename or member change does not reset its unread state (ERROR-087 A)
- **Setup:** a legacy (v1, up to 6 members) group with read messages, pinned and muted on the device under test.
- **Steps:** with the chat closed, have another member rename the group or the owner add a member.
- **Pass:** no badge appears and the pin and mute stay, and the group keeps its place in the list. Also run it for a v2 group (it
  passed before the fix too).
- **Source:** ERROR-087 (A): the legacy `Create` / `State` frames upserted a fresh row; now `upsertLegacyGroupConversation` copies it.
- **Status:** TODO

### UNREAD-05 — A message that arrives while the app is in the background with a chat open (ERROR-087, open question)
- **Setup:** an Android phone, a direct chat with a peer, all read.
- **Steps:** open the chat, press **Home** (not back), have the peer send a message, wait 10 s, then open the app and go to the list
  (not into the chat).
- **Observe, then decide:** does the list show a badge of 1, and did the peer's copy go to Read while the phone was in the background?
  The fix did not change this (`onStop` does not close the chat). If the sender sees Read for a message the owner never saw, the
  owner must decide whether `onStop` should close the conversation; record the answer in ADR-062 and file the change.
- **Pass:** a badge of 1 and the sender's copy still Delivered. Anything else is the open question, not a regression.
- **Source:** ERROR-087 "Not fixed / not covered" (b).
- **Status:** TODO

### GCALL-08 — A group call from a member the others are not paired with reaches them (ERROR-088)
- **Setup:** a v2 group of owner O and members X, Y, Z (X, Y, Z are each paired with O only, so X, Y and Z are vouched to each other);
  all online on one Wi-Fi. Run it twice: in **STANDARD** and with X in **ECO**. Enable the logs: `adb logcat -v time -s GROUP_CALL:I`
  or `~/.flash/desktop.log`, and note the "Active sessions" count on X at the moment of the tap.
- **Steps:** X starts a group call (voice, then video). Watch O, Y and Z for 30 s. On Y, if it only shows the banner, tap Join.
- **Pass:** O, Y and Z all ring (or show the ongoing-call banner within ~8 s, one dial plus one presence tick) in both modes, Y and Z can
  join from the banner or the ring, and X's call shows all of them as invited then connected. In the log of X: for a member with no
  session at the tap, a dial (`ensureSession`) and either the invite going out or `Invite for call ... not delivered (no usable
  session yet); will offer it again`, and later the delivery; no `left out` line for Y or Z.
- **Pre-fix (code reading):** only O rang; Y and Z never saw the call, even after X and Y connected a moment later; X got no message.
- **Source:** ERROR-088 (ADR-061); `isGroupCallMember` + dial on demand + invite retry + announce-only members.
- **Status:** TODO

### GCALL-09 — A caller is told when members cannot be reached (ERROR-088, after the fix)
- **Setup:** as `GCALL-08`, with Y's Wi-Fi off.
- **Steps:** X starts a call.
- **Pass:** X's tile for Y reads **"Not reachable yet"** (not "Invited"), the call runs with O and Z, and when Y comes back within the
  ring window (45 s) Y rings and the tile changes to "Invited" then connects. `GROUP_CALL` shows `... not sent yet:` / `... not
  delivered` lines naming the cause for Y. After 30 s with nobody joined the outgoing call ends as before (ERROR-086).
- **Source:** ERROR-088 (ADR-061) fixes 4, 6 and 7.
- **Status:** TODO

### GCALL-10 — A member the caller cannot reach at all still sees the call through another participant (ERROR-088)
- **Setup:** a v2 group of O, X, Y, Z as in `GCALL-08`, but Z can reach O and cannot reach X (a network that isolates clients from each
  other, or X and Z on different subnets with O bridging). Hardest of the ERROR-088 tests; skip it and record BLOCKED if no such
  network is at hand.
- **Steps:** X calls, O accepts, watch Z for 15 s, then tap Join on Z.
- **Pass:** Z shows the ongoing-call banner within ~8 s of O joining (O's presence tick tells it: O got the member list from X's invite);
  Join connects Z to O (and to Y), and X appears in Z's call only if some path exists. X's tile for Z reads "Not reachable yet" until
  then. No crash and no stuck "Connecting…" on Z (the connect deadline ends a join that reaches nobody).
- **Source:** ERROR-088 (ADR-061) announce-only members; `FlashGroupCallReachTest` "an incoming call tells every member of the invite".
- **Status:** TODO

## 4k. Edge-case audit (`docs/audit/2026-10-01-chat-edge-case-audit.md`, ERROR-089…094, 2026-10-01)

The audit read the code and found these gaps; **nothing was run on a device and nothing was fixed**, so each test below is written
against the *expected current behaviour* ("Now") and a target ("Pass once fixed"). Run them on any build to confirm the audit, and again
after a fix. A test that matches "Now" is a confirmed defect, not a failure of the tester. The audit also lists 63 unchecked cases (❔);
those are not tests yet: turn one into a test here when it is picked up.

### EDGE-01 — The group keeps working when its owner is gone (ERROR-090, Option D)
- **Setup:** a v2 group of three: owner O, members A and B. A and B are **not** paired with each other (vouched through O). Then **clear
  data** on O (or uninstall it).
- **Steps:** A and B chat in the group for 5 minutes; A places a group voice call to B; A opens the member sheet and taps **Add members**;
  note what the roster shows for O; B restarts the app. A taps "Continue in a new group".
- **Pass (before fix):** the chat and the call work, O stays listed as an active member and offline ("Not reachable yet" in the
  call), Add members does nothing and says nothing; B still reaches A after the restart (vouched pins persisted).
- **Pass once fixed (built 2026-10-01):** "Add members" is hidden for non-owners in v2 groups; A taps "Continue in a new group", creating a new v2 group owned by A with B, while the old group remains read-only history.
- **Source:** ERROR-090, ADR-063. **Status:** TODO

### EDGE-02 — The owner leaves on purpose (ERROR-090, Option A / ADR-063)
- **Setup:** the same group, O still present.
- **Steps:** on O open **Leave group**; read the dialog; select successor admin from list and confirm; on successor try Add members.
- **Pass (before fix):** the dialog is the same text a member sees (no warning, no successor choice); afterwards nobody can add or remove
  anyone; the O row is a tombstone and message ticks complete normally.
- **Pass once fixed (built 2026-10-01):** the dialog warns the owner and presents eligible members with radio buttons. When confirmed, the successor is promoted to admin before O leaves, and the successor can add and remove regular members.
- **Source:** ERROR-090, ADR-063. **Status:** TODO

### EDGE-02b — Admin promotion and admin member management (ADR-063)
- **Setup:** v2 group with owner O, member A, member B, non-member C.
- **Steps:** O opens Group Members sheet and taps "Make Admin" on A. A opens Group Members sheet and adds C. A tries to remove B. A tries to remove O.
- **Pass once fixed (built 2026-10-01):** A's role updates to Admin for all members. A can add C to the group. A can remove regular member B. A cannot remove owner O ("Remove" option hidden or rejected).
- **Source:** ADR-063. **Status:** TODO

### EDGE-03 — One dead member and the status of every group message (ERROR-090)
- **Setup:** a v2 group of three (O, A, B), all online.
- **Steps:** turn B's Wi-Fi off and leave it off. A sends 3 messages. Check A's and O's bubbles at once, at 10 minutes and at 35 minutes;
  open Message Info on A's first message.
- **Pass (today):** O has the messages; A's ticks stay at sent; after 30 minutes A's messages turn **FAILED** and the failed icon does
  nothing when tapped. Turn B's Wi-Fi back on: B catches up and A's messages may flip to delivered.
- **Pass once fixed:** A's bubble reads delivered to O and pending for B, never FAILED while only unreachable members are missing.
- **Source:** ERROR-090 (2), ERROR-089. **Status:** TODO

### EDGE-04 — A 1:1 message to a peer that is offline for 31 minutes (ERROR-089)
- **Setup:** two paired phones, a direct chat.
- **Steps:** turn B's Wi-Fi off; A sends "hello"; wait 31 minutes; turn B's Wi-Fi on; wait 5 minutes. Tap the failed icon on A.
- **Pass (today):** the message is FAILED on A after 30 minutes, B never receives it, tapping the icon does nothing.
- **Pass once fixed:** B receives it, or A can retry it with one tap.
- **Also check:** the same with 20 minutes offline: B gets it as soon as Wi-Fi returns (expected to work today).
- **Source:** ERROR-089. **Status:** TODO

### EDGE-05 — Oversize text (ERROR-091)
- **Setup:** a v2 group and a direct chat.
- **Steps:** paste **20,000 characters** into the group composer and send; then paste about **3 MB** of text into the direct chat, then
  about **5 MB**. Watch the receivers and `adb logcat` for `exceeds size guard`.
- **Pass (today):** the group message shows sent on the sender and appears on nobody's phone; the 5 MB message makes the session drop and
  reconnect repeatedly (a call or transfer on that session is cut).
- **Pass once fixed:** the sender is told the text is too long and nothing oversize is sent.
- **Source:** ERROR-091. **Status:** TODO

### EDGE-06 — A peer's clock is wrong (ERROR-092)
- **Setup:** two paired phones. Turn off automatic time on B and set it **one day ahead**.
- **Steps:** B sends a message; A sends a message; B sends another. Then set B's clock **one day behind** and repeat. Restore time.
- **Pass (today):** on A, B's messages sort after A's newer message in the first run and into old history in the second; the unread badge
  counts follow that order.
- **Pass once fixed:** the order follows arrival, or the peer's time is clamped.
- **Source:** ERROR-092. **Status:** TODO

### EDGE-07 — The clock steps forward while messages are queued (ERROR-092)
- **Setup:** two paired phones; B's Wi-Fi off; A queues 3 messages.
- **Steps:** on A set the clock forward by one hour; look at the 3 messages.
- **Pass (today):** all three become FAILED at the next drain pass although only seconds went by.
- **Source:** ERROR-092. **Status:** TODO

### EDGE-08 — File names (ERROR-093)
- **Setup:** Android to Android and Android to Windows. Files: `照片 ñ.jpg`, `تقرير.pdf`, a 150-character name ending in `.pdf`; a folder
  containing `a b.txt` and `a_b.txt`; for Windows also `A.txt` with `a.txt` in one folder, and files named `CON.txt` and `NUL`.
- **Steps:** send each, accept, open the received item and look at the stored name and the contents of the folder.
- **Pass (today):** non-ASCII names become underscores, the long name loses `.pdf`, the colliding names end as one file (the second
  overwrites the first), reserved names fail or are altered; no file escapes the transfer folder in any case.
- **Pass once fixed:** names are kept, extensions survive, no overwrite.
- **Source:** ERROR-093. **Status:** TODO

### EDGE-09 — Delete for everyone while the other side is offline (ERROR-094)
- **Setup:** two paired phones (and the same in a v2 group of three).
- **Steps:** B's Wi-Fi off; A sends nothing new, picks an old message and uses **Delete for everyone**; turn B's Wi-Fi on; wait 5 minutes.
- **Pass (today):** the message is gone on A and **still shown on B**. In the group, a member that was offline keeps it too.
- **Source:** ERROR-094. **Status:** TODO

### EDGE-10 — A reaction while the other side is offline (ERROR-094)
- **Steps:** B's Wi-Fi off; A reacts to a message; B's Wi-Fi on; compare the reaction on both phones.
- **Pass (today):** A shows the reaction, B never does.
- **Source:** ERROR-094. **Status:** TODO

### EDGE-11 — The receiver's storage is full (ATT-01, not yet an ERROR)
- **Setup:** fill the receiver's storage to under 100 MB free. Send a 500 MB file.
- **Pass:** a clear error on both sides, no crash, no half file left shown as complete, and the chat keeps working. If it crashes or
  stalls forever, add an ERROR and fix; the audit found no free-space check.
- **Status:** TODO

### EDGE-12 — A zero-byte file (ATT-04)
- **Steps:** send an empty file from Android to Android and to Windows.
- **Pass:** it completes or is refused with a message; no stuck "0 %" card, no crash.
- **Status:** TODO

### EDGE-13 — The database cannot write because storage is nearly full (LIFE-04)
- **Setup:** storage nearly full (under 20 MB). 
- **Steps:** receive 20 messages and send 5.
- **Pass:** no crash; a message that cannot be stored is reported or retried. The audit found no `SQLiteFullException` handling.
- **Status:** TODO

### EDGE-14 — Search with `%` and `_` (MSG-16)
- **Steps:** have messages "100% sure", "1000 sure" and "a_b", "axb"; search `100%`, then `a_b`.
- **Pass (today the audit expects a defect):** `100%` also matches "1000 sure" and `a_b` also matches "axb".
- **Status:** TODO

### EDGE-15 — Delete a group chat without leaving, then a message arrives (GO-18)
- **Steps:** in a v2 group delete the chat from the list without leaving; another member sends a message.
- **Pass:** note what happens: does the group come back, with what title, with only the new message, and is a catch-up run? Documented
  as accepted ("deleting a chat without leaving keeps its rows and vouches"); this records what the user sees.
- **Status:** TODO

### EDGE-16 — Both phones call each other at the same moment (CALL-01)
- **Steps:** A and B tap the call button within one second of each other, 10 times.
- **Pass:** each round ends with one connected call or two clean rings that resolve, never two calls on one pair, never a stuck screen.
- **Status:** TODO

### EDGE-17 — A cellular call or an alarm during a Flash call (CALL-03)
- **Steps:** during a connected call, ring the phone from a third phone; answer it; decline it on another run; let an alarm ring.
- **Pass:** the Flash call mutes or pauses sensibly and resumes or ends cleanly; no one-way audio afterwards.
- **Status:** TODO

### EDGE-18 — Windows: first-run firewall prompt, sleep and resume (NET-09, LIFE-10)
- **Steps:** on a clean Windows profile start Flash and **deny** the firewall prompt; look at Nearby from a phone. Then allow it, connect,
  put the PC to sleep for 10 minutes, wake it, send a message each way.
- **Pass:** a denied prompt is explained somewhere; after resume the session returns and queued messages arrive.
- **Status:** TODO

## 4l. Group call from a caller not paired with every member (ERROR-095, 2026-10-01)

Capture first: `~/.flash/desktop.log` is **overwritten at every launch**, so copy it before restarting the desktop app; on a phone use
`adb logcat -v time -s GROUP_CALL:I CHAT:I`. A FAIL here needs the `GROUP_CALL` lines of the caller **and** of one member that did not ring.

### GCALL-11 — A new group made while every member is online is v2 and every member can be called (ERROR-095)
- **Setup:** a phone P paired with members A, B and C; A, B and C are **not** paired with each other. All four online on one Wi-Fi, all on
  this build. (Not the desktop, unless it is paired with all three.)
- **Steps:** on P create a group with A, B, C. Open each member's group info: the group id is not shown, so read it from the log line
  `Group v2 created: group=g2-...` on P. Then on A start a group call (voice, then video). Watch P, B and C for 30 s.
- **Pass:** the log line says `Group v2 created` (not `Group created as legacy`); P, B and C ring (or show the ongoing-call banner within
  ~8 s) although A is not paired with B or C; all can join; A's screen shows B and C as invited, then connected.
- **Source:** ERROR-095, ADR-064, ADR-061, ADR-044 V2. **Status:** TODO

### GCALL-12 — The old legacy group: the caller sees who is missing, and the callee's log says why it declined (ERROR-095)
- **Setup:** the owner's existing legacy group (UUID id) with Ocelot, Gazelle, Quokka; the desktop is not paired with Quokka. Capture the
  logs of the desktop **and of Gazelle** (`adb logcat -v time -s GROUP_CALL:I`).
- **Steps:** the desktop starts a group call. Look at the desktop's call screen and at Gazelle's log.
- **Pass:** the desktop's screen lists Quokka with "Not paired with you" (not Invited, not missing); the desktop log has
  `N member(s) callable, 1 left out`; if Gazelle declines, its log has `declined: busy in ...` or `declined silently: <reason>`, and
  after a **cold restart** of Gazelle the same call rings it (a cold restart separates "busy zombie" from "untrusted").
- **Pre-fix:** Quokka absent from the screen, no reason anywhere; Gazelle declined in 140 ms with no log line.
- **Source:** ERROR-095. **Status:** TODO

### GCALL-13 — Creating a group while a member is offline is refused with the member's name (ERROR-095)
- **Setup:** a phone P paired with A and B; turn B's Wi-Fi off and wait until P shows B offline (and no session in the log).
- **Steps:** on P create a group with A and B. Then turn B's Wi-Fi on, wait until B shows online, create it again. Repeat on the desktop
  (paired with both).
- **Pass:** the first attempt shows "Wait until <B's name> show as online, then try again..." (toast on Android, snackbar on the
  desktop), nothing is created and no chat appears; the second attempt creates a `g2-` group. A member that runs an **old build** and is
  online still yields a legacy group, with `Group created as legacy: [...]` in the log.
- **Source:** ERROR-095, ADR-064. **Status:** TODO

### GCALL-14 — An ended call never leaves a device answering "busy" (ERROR-095 follow-up of ERROR-086)
- **Setup:** three phones in one group (any kind). Capture `GROUP_CALL` on the callee.
- **Steps:** place a group call, answer it, end it from the caller, then end it from the callee side; repeat 5 times, ending in different
  orders (caller first, callee first, both within a second, the callee's screen off). After each end, start a new call from the other phone.
- **Pass:** every new call rings; no `declined: busy in group call` line appears while no call is on screen; the overlay clears ~2 s after
  each end.
- **Source:** ERROR-095 (zombie slot), ERROR-086. **Status:** TODO

## 4m. A late joiner connects to every member already in the group call (ERROR-096, 2026-10-01)

Capture first, and **start the capture before the call rings**: `adb logcat -v time -s GROUP_CALL:I WS:I > phone-<name>.txt` on every phone
(the owner's last log began after the accept, which hid the one thing still unexplained), and copy `~/.flash/desktop.log` before the next
desktop launch (it is overwritten). Include the **caller's** log.

### GCALL-15 — The second callee to accept connects to the first one (ERROR-096)
- **Setup:** three devices in one v2 group, all paired through the owner (a phone caller C, a phone A, the desktop D); note which of A and D
  has the lower device id (the lower one answers, the higher one offers). Repeat with the roles swapped so each pair is the late joiner once.
- **Steps:** C starts a video group call. A accepts and waits 20 s. Then D accepts. Watch all three screens for 30 s.
- **Pass:** within about 12 s of D accepting, D and A show each other as connected (video or audio flowing) and the logs have a
  `Leg <peer> pc#1 ... Connected` line on both; neither side has a leg stuck in CONNECTING; on the lower-id device the log may show up to three
  `has waited ... for an offer; telling it directly` lines but not more.
- **Pre-fix:** the lower-id device's leg to the other stayed CONNECTING for the whole call (27 s in the owner's log), no offer was sent.
- **Source:** ERROR-096, ADR-065. **Status:** TODO

### GCALL-16 — Capture: does the phone send `GroupPresence` after it accepts? (ERROR-096, unexplained)
- **Setup:** as GCALL-15 with the capture started **before** the call rings, on the phone that accepts first and on the caller.
- **Steps:** place the call, accept on the phone, keep it open 40 s.
- **Pass:** the phone's log has `Call sendFrame action=GroupPresence peer=<caller>` roughly every 4 s and a `VideoRequest` (or
  `video route ... receive={<peer>}`) once a video stream is wanted; **or**, if it does not, the log has a refusal line naming the gate
  (`logRefusal`, ADR-061) that explains why. Either result closes the question; "no frames and no refusal line" means a new bug.
- **Pre-fix:** 54 s of log with no presence, no refusal and no video on the Android↔caller leg (`vin 0.0fps`, `vout active=false`).
- **Source:** ERROR-096 (not proven). **Status:** TODO

### GCALL-17 — A member who joins late in a larger call, and a full call still turns the extra member away (ERROR-096)
- **Setup:** four or more devices in one v2 group, every member on this build.
- **Steps:** one starts the call; two accept at once; a third accepts after 40 s; if the group has 9+ video-capable members, let the
  extra ones join until the cap (8 video, 12 voice) is reached.
- **Pass:** every pair of members that accepted ends up connected (each device's log shows a Connected leg per other member); a member
  past the cap sees "call is full" and is **not** shown as a connected tile; no device logs more than 3 `telling it directly` lines per
  leg; CPU and heat do not spike at the moment of the late accept.
- **Source:** ERROR-096, ADR-065. **Status:** TODO

## 4y. Group call participant list shows only group members (ERROR-103, 2026-10-06)

### GCALL-18 - No tile for a device that is not in the group
- **Setup:** a v2 group with 3 devices (A caller, B, C). Optionally remove C from the group on A while B is offline, then start a call on B.
- **Steps:** place a group call; look at the participant list on every device; capture `adb logcat -v time -s GROUP_CALL:I`.
- **Pass:** every tile is a current group member; no raw device id of a non-member appears; a log line "not an active member of group=" appears if a stale list was received. Members who are unpaired may still show an id (known naming gap).
- **Source:** ERROR-103.
- **Status:** TODO

## 4y2. Group call leftovers and video feedback (ERROR-104, 2026-10-06)

### GCALL-19 - The "join call" banner goes when the call really ends, and stays while it can be joined
- **Setup:** a v2 group of 3 devices (A, B, C), all on this build. C stays out of the call (never taps Join).
- **Steps:** A starts a call, B joins. Watch C's chat. B hangs up (A is still there), then A hangs up.
- **Pass:** C shows the banner while A and B are in the call, stays while only A remains, and loses it within about 2 s of A's hangup (not 12-17 s later). C's log has `GroupHangup`-driven removal, no `Join` possible for the ended call. A device that left a call that others are still in keeps the banner and can rejoin.
- **Source:** ERROR-104.
- **Status:** TODO

### GCALL-20 - A late invite does not ring after the caller hung up
- **Setup:** a group where one member is slow to dial (screen off, or just out of Wi-Fi range for a moment).
- **Steps:** A starts a call and hangs up within 2 s, before the slow member's session is up. Bring the member back.
- **Pass:** the member's phone never rings, or stops ringing at once; log shows `Invite from ... ignored: that call has already ended`. A fresh call afterwards still rings.
- **Source:** ERROR-104.
- **Status:** TODO

### GCALL-21 - No presence or invite is sent after the call ended
- **Setup:** as GCALL-20, capture `adb logcat -v time -s GROUP_CALL:I` on A.
- **Steps:** end a call while an invitee is still being dialed.
- **Pass:** no `GroupInvite` or `GroupPresence` is sent by A after its `ending reason=` line.
- **Source:** ERROR-104.
- **Status:** TODO

### GVID-08 - Tapping a tile whose video cannot come says why
- **Setup:** a video group call of 4 devices.
- **Steps:** (a) tap a tile whose owner turned the camera off; (b) tap someone while their device is at its send limit (3+ other watchers on a 2.4 GHz link); (c) mute that person as well; (d) with the sender's device hot (or `acceptNew=false` test hook), tap them; (e) block the link between you and them for 20 s (airplane mode on them) after tapping.
- **Pass:** (a) "Camera off"; (b) "Video busy"; (c) "Video busy · Muted" (and "Camera off · Muted"); (d) "Too hot to send video"; (e) "Requesting video…" then, after about 12 s, "Video not responding", and the video appears by itself when the link returns. A granted video whose picture has not arrived yet reads "Starting video…". Their own camera-off does not hide "Muted".
- **Source:** ERROR-104, ADR-066.
- **Status:** TODO

## 4y3. Call media failures, camera errors, data-saver words and voice-to-video (ERROR-105, ADR-078, ADR-079, 2026-10-06)

### CALLMEDIA-01 - A busy microphone says so
- **Setup:** two devices, a voice call. On the callee, start another app that holds the microphone (a voice recorder, or a call from the SIM).
- **Steps:** place the call, answer it on the callee; capture `adb logcat -v time -s CALL:I`.
- **Pass:** the callee's screen ends with "Microphone is busy or unavailable" (not "Call failed"); the caller gets a Decline; log has `accept: media start failed (MIC_UNAVAILABLE)`. With the microphone permission revoked in Settings the text is "Microphone permission needed".
- **Source:** ERROR-105 item A, ADR-079.
- **Status:** TODO

### CALLMEDIA-02 - Denying the camera on an incoming video call joins audio-only
- **Setup:** Android callee with CAMERA not granted (revoke it in Settings), microphone granted. Any caller.
- **Steps:** the caller places a video call; the callee taps Accept and denies the camera prompt.
- **Pass:** the callee toast reads "Joining without camera" and the call connects with audio; the call screen shows "Joined without camera: camera permission is off" (dismissible); the callee's camera button reads "Video off"; the caller's tile for the callee shows camera off; the callee can hear and be heard. Declining the microphone prompt still ends the attempt with the microphone message.
- **Source:** ERROR-105 item B, ADR-079.
- **Status:** TODO

### CALLMEDIA-03 - A camera taken by another app mid-call shows a banner and can be retried
- **Setup:** a 1:1 video call between two Android devices.
- **Steps:** on one device open another camera app (or the system camera) so it takes the camera from Flash; watch the call screen; close the other app and tap **Try again**.
- **Pass:** within a few seconds the banner "Camera stopped. Another app may be using it" appears with **Try again**, the dock shows "Video off", the other device shows camera off for that tile and the call audio continues. After Try again the camera is back, the banner goes and the other device sees video again (no renegotiation: log has no new offer). Run it on Windows by unplugging a USB webcam: nothing is shown (no hook there, documented); the toggle still works after replugging.
- **Source:** ERROR-105 item C.
- **Status:** TODO

### CALLMEDIA-04 - A flip that cannot happen says so and does not stop the camera
- **Setup:** a video call on a device with one camera (or a desktop with one webcam).
- **Steps:** tap **Flip**.
- **Pass:** "Couldn't switch camera" shows for about 5 s and clears itself; the camera keeps running; the peer keeps seeing video.
- **Source:** ERROR-105 item C.
- **Status:** TODO

### CALLMEDIA-05 - A group call joined without a camera
- **Setup:** a group video call of 3 devices; one Android device has CAMERA revoked.
- **Steps:** that device accepts the invite and denies the camera prompt.
- **Pass:** it joins with audio, shows "Joined without camera", and the other two show its tile as camera off (not "Requesting video...").
- **Source:** ERROR-105 items A to C (group session), ADR-079.
- **Status:** TODO

### GVID-09 - Tapping a tile under data saver or Show fewer says why nothing appears
- **Setup:** a video group call of 4 devices.
- **Steps:** (a) turn data saver on (More panel) and tap a tile; (b) turn it off, turn on "Show fewer videos" and tap a tile that is not the main one; (c) tap the main one; (d) in compact (phone) mode tap a chip in the strip with TalkBack on.
- **Pass:** (a) "Video is off to save data"; (b) "Showing fewer videos"; (c) no such message (it holds the one video); (d) TalkBack reads the name, shown / not shown and the same words. A muted person still reads "Muted", a camera-off one "Camera off".
- **Source:** ERROR-105 item D.
- **Status:** TODO

### VUP-01 - A voice call becomes a video call (the first real check of the SDP risk)
- **Setup:** two devices on this build, a connected voice call. Run Android to Android (caller adds, then callee adds) and Android to Desktop in both roles. Capture `adb logcat -v time -s CALL:I` on the Androids and the desktop log.
- **Steps:** tap the **Camera** button on one device and allow the camera. Then on the other device tap **Camera** too.
- **Pass:** the first device shows its own preview and the other shows the first's video within about 3 s without the audio dropping; the other device starts with its camera off and a **Camera** button; after it taps, both see both videos. Log shows `camera added to the call`, a `video upgrade offer delivered=true` on the caller, a `remote video track` on the receiver and no `ending`. Repeat once while both are on a hotspot and once with a 2 minute call afterwards (the call must stay up).
- **Source:** ERROR-105 item E, ADR-078.
- **Status:** TODO

### VUP-02 - A peer without `cv1` is never offered the button
- **Setup:** one device on this build, one on an older build (before this change), voice call.
- **Steps:** look at the call screen on the new build.
- **Pass:** no **Camera** button; no `vu` or `m=video` offer is sent (log); the call is unchanged. The HELLO of the new build shows `cv1` in `caps`.
- **Source:** ADR-078.
- **Status:** TODO

### VUP-03 - Upgrading in the background-sensitive path keeps the microphone type
- **Setup:** Android 14 or newer, a connected voice call, Flash in the foreground on device A.
- **Steps:** (a) A taps **Camera**; (b) separately, put A in the background with the screen on and let B add a camera so A's call flips to video; check `adb shell dumpsys activity services com.transfer.flash` for the foreground service type.
- **Pass:** (a) the service type gains `camera` and keeps `microphone`; (b) the type stays `microphone` (no `camera`), the call audio continues, there is no `startForeground(type=...) refused` line, and A's own camera stays off until the user opens the app and taps **Camera**.
- **Source:** ADR-078 (foreground service consequence).
- **Status:** TODO

### VUP-04 - An upgrade during an ICE restart
- **Setup:** a connected voice call on Wi-Fi; Android to Android.
- **Steps:** switch the callee's Wi-Fi off and on to force an ICE restart, and tap **Camera** on either device within a second of the reconnect.
- **Pass:** either the video arrives once the connection is back, or the camera preview shows with no remote video and the call stays up and audio continues (the request is retried when the connection or signaling returns, so the video should arrive; if it does not, that retry failed on this stack); in no case does the call end because of the upgrade. Record which one happened.
- **Source:** ADR-078 (known risk).
- **Status:** TODO

## 4z. Persistent log, export and swarm restart prompt (ADR-077, 2026-10-06)

### LOG-01 - The log survives without adb
- **Setup:** debug or release build installed on a phone; no adb attached.
- **Steps:** use the app for a minute (open chat, start a transfer), force-stop it, reopen it, Settings > Diagnostics > Export logs, send the file to the desktop.
- **Pass:** the file starts with the device header and holds lines from before the force-stop with tags such as `DISCOVERY`, `GROUP_CALL`, `SWARM`; no `secret=`, invite link or 64+ character key text appears.
- **Source:** ADR-077.
- **Status:** TODO

### LOG-02 - A crash is recorded
- **Setup:** a debug build; provoke a crash (a test hook or kill a worker with an exception).
- **Steps:** crash, reopen, export.
- **Pass:** an `E/CRASH: uncaught in thread` entry with the stack trace is in the export.
- **Source:** ADR-077.
- **Status:** TODO

### LOG-03 - The log stays small
- **Setup:** a phone left running with groups and calls for a day.
- **Pass:** `files/logs` holds at most 5 files and under ~5.5 MB; no slowdown while a large transfer runs (compare speed with EXP numbers).
- **Source:** ADR-077.
- **Status:** TODO

### SWM-34 - Restart prompt for the swarm switch
- **Setup:** Android build, swarm switch off.
- **Steps:** Settings > turn "Group file sharing (swarm, experimental)" on; answer "Later", then repeat and answer "Restart now".
- **Pass:** "Later" keeps the app open; "Restart now" closes and reopens Flash within about 3 s on the Home screen; the switch is still on; logcat or export shows `SWARM` lines at start. Repeat on a Transsion handset (a restart killed by the system must not leave a half-started app).
- **Source:** ADR-077.
- **Status:** TODO

## 4n. Group video audit (ERROR-097 / ADR-066, 2026-10-01)

Nothing here was run on a device. Capture on every phone: `adb logcat -v time -s GROUP_CALL:I WS:I`; copy `~/.flash/desktop.log` before the
next desktop launch. Useful log lines: `video route`, `Leg <peer> video send=on|off height=`, `video sender tuned ... concession=`, `Leg <peer>
voice priority: video <from> -> <to>`, `Leg <peer> ... rebuilding`.

### GVID-01 — Turning the camera off stops the video to the people already watching (ERROR-097 #1)
- **Setup:** three devices in a video group call, A sending to B and C (both showing A's tile with video).
- **Steps:** A turns its camera off, waits 10 s, turns it on.
- **Pass:** within about 2 s of "off" both tiles show A's avatar and "Camera off"; A's log has `video send=off` for B and C and the `tuned`
  line shows `active=false`; A's outbound video bytes (the `CALL_DIAG` line) stop growing; after "on" B and C show A's video again within
  about 5 s with no action on their side.
- **Pre-fix:** the existing watchers kept receiving an encoded stream while the UI said the camera was off.
- **Source:** ERROR-097 #1. **Status:** TODO

### GVID-02 — A lost request is asked again (ERROR-097 #4)
- **Setup:** three devices on one Wi-Fi in a video call. On B, turn Wi-Fi off for about 3 s right as the call connects (or while B changes
  which participant is pinned).
- **Steps:** B pins A after the blip and waits 15 s.
- **Pass:** B's log shows a second `VideoRequest` to A with a new sequence (about 5 s after the first) and then A's grant; A's tile on B
  shows video without B doing anything else. No further `VideoRequest` to A once granted (check 60 s of log).
- **Pre-fix:** a request lost in a session gap was never repeated and the tile stayed on "Requested" for the rest of the call.
- **Source:** ERROR-097 #4. **Status:** TODO

### GVID-03 — A pinned peer that turns the request down leaves no ghost video on a one-video phone (ERROR-097 #6)
- **Setup:** one LOW-tier phone P (room for one video) and two other devices X and Y; make X refuse (X at its send cap, or hot).
- **Steps:** on P pin X while X refuses; watch P's log and the thermal/CPU for 30 s.
- **Pass:** P's tile for X says Busy; P's log shows `receive={}`: no video arriving from Y, and no decoder running (CPU not above the
  idle-call level). Unpinning X brings Y's video back.
- **Source:** ERROR-097 #6. **Status:** TODO

### GVID-04 — Native surfaces exist only for tiles with a picture (ERROR-097 #14)
- **Setup:** five or more devices in a video call; one MEDIUM or HIGH phone as the observer.
- **Steps:** on the observer run `adb shell dumpsys SurfaceFlinger --list | grep -c -i <package>` (or the layer list in Developer options)
  while the call shows 5 tiles, then after "Show fewer".
- **Pass:** the layer count for the call screen equals the videos actually arriving plus the local preview, not one per participant;
  a tile whose peer turned the camera off or was turned down shows the avatar and adds no layer; rotation and a pin change do not leave a
  black tile or a frozen frame; a track renegotiation does not flash the tile.
- **Source:** ERROR-097 #14. **Status:** TODO

### GVID-05 — A bad link costs only that leg its video, and the setting turns it off (ERROR-097 #9)
- **Setup:** three devices on a phone hotspot (or any weak link); one device D moves away from the access point until its leg is lossy,
  the other two stay close. "Prioritise voice quality" on (the default).
- **Steps:** hold the call 60 s with D far, then bring D back, then switch "Prioritise voice quality" off in Settings and repeat.
- **Pass:** the log shows `Leg <D> voice priority: video FULL -> REDUCED_BITRATE` (and further rungs if it stays bad) for D's leg **only**;
  the two close devices keep full video to each other; D's audio stays intelligible; about 5 s after the link is clean the rung steps
  back, and the `tuned` line shows the floor (`min=`) only at FULL. With the setting off no `voice priority` line appears and a reduced
  leg returns to full on the next tick.
- **Pre-fix:** the group had no voice priority at all; the 1:1 call did.
- **Source:** ERROR-097 #9. **Status:** TODO

### GVID-06 — A leg that stays Disconnected after a Wi-Fi roam is rebuilt (ERROR-097 #16)
- **Setup:** three devices in a call; on B switch the Wi-Fi network (5 GHz to 2.4 GHz of the same router, or off and on after 3 s).
- **Steps:** wait 30 s. Repeat with the hotspot owner moving.
- **Pass:** if the leg to the higher-id peer stays `Disconnected`, the log shows `pc#N failed; rebuilding (1/3)` about 10 s later (from the
  higher-id device, the offerer) and a new `pc#N+1 created`, then the leg is Connected and video returns; a leg that heals by itself within
  10 s is **not** rebuilt; while signaling to the peer is down no rebuild is logged.
- **Pre-fix:** the leg stayed Disconnected for the rest of the call.
- **Source:** ERROR-097 #16. **Status:** TODO

### GVID-07 — A muted talker does not evict a watcher; a departed peer holds no slot (ERROR-097 #5, #7)
- **Setup:** four devices where the sender S has a send cap of 1 or 2 (a LOW or MEDIUM phone) and two or more watchers.
- **Steps:** (a) S mutes the microphone and makes noise next to it while a third device asks to watch S; then (b) S unmutes and talks; (c) a
  watcher hangs up (during a pin change) and the log is read for the rest of the call.
- **Pass:** (a) no existing watcher is dropped and the new one gets "Busy"; (b) talking makes room by dropping the oldest unpinned watcher
  (owner decision Q5); (c) after the hangup the log shows no `video send=on` for that peer and S's free slots return to the cap.
- **Source:** ERROR-097 #5, #7. **Status:** TODO

### Measurements added to section 5
`MEAS-09` (group video floor value) was added; the CPU threshold is `MEAS-05` and the LOW-tier second watcher / encoder instances are
part of `MEAS-03`. They are not tests of ERROR-097 and do not block it.

## 4o. Transsion / Infinix screen-off freeze: candidate fixes (owner's list, 2026-10-02)

Nothing here was run. Source: `docs/android-platform-notes.md` addendum of 2026-10-02 and ERROR-074. Do these on the Infinix X6882B
(Android 14) with a second phone as the sender. Before trusting any result, capture `adb logcat -v time | findstr Hiber`.

### HIB-01 — Which Phone Master activity opens the autostart screen on the Infinix?
- **Setup:** the Infinix with the current dev build; Phone Master installed (default).
- **Steps:** (a) run `adb shell cmd package resolve-activity --brief -n com.transsion.phonemaster/com.transsion.phonemaster.autostart.AutoStartActivity`
  and the same with `AutoStartManageActivity`; (b) in the app, Settings, "Background transfers", note where the OEM screen lands; (c) enable
  autostart for Flash there, lock the screen for 5 minutes and send a message from the other phone every 30 s.
- **Pass:** at least one class resolves and its screen opens on the autostart list for Flash (record which); and after (c) either the
  logcat shows no `freeze uid` for Flash during the 5 minutes, or it still does and that is written down (then autostart alone is not the fix).
- **Source:** ERROR-074, platform notes 2026-09-28 and 2026-10-02. **Status:** TODO

### HIB-02 — Does a silent audio loop in a `mediaPlayback` service keep Flash running with the screen off?
- **Setup:** Infinix X6882B (`X6882B-H8915STU-U-OP-250311V392`, Android 14, XOS 14.5.0) with Hiber active; looping silent PCM track (`AudioTrack.MODE_STATIC`) under `mediaPlayback` foreground service via `TranssionHiberKeepAlive`.
- **Steps:** Started `FlashBackgroundService` / `DaemonProbeService`, sent to background, locked screen for 3+ minutes, observed `adb logcat -s Hiber/importantScene Hiber/sceneManager HIBER_KEEPALIVE DAEMON_PROBE` and checked `/sys/fs/cgroup/uid_10482/cgroup.freeze` and `/dev/freezer/frozen/tasks`.
- **Pass:** Zero `freeze uid` calls for Flash across the entire screen-off period. Hiber logged `Hiber/importantScene: audio_mix: packageName=com.transfer.flash` every evaluation cycle. `cgroup.freeze` = 0 (unfrozen). Process remained absent from `/dev/freezer/frozen/tasks` (while other apps like Facebook, Opera, Modefin were frozen). 0 late beats across 183 s. Network data consumed: 0 bytes. Volume: inaudible. Sockets remain alive without being destroyed. Production code integrated into `FlashBackgroundService` via `TranssionHiberKeepAlive.kt`.
- **Source:** Option 2, 2026-10-02; firmware mechanics confirmed in `services.jar` (`TranImportantScene`, `TranAppStateManager`, `MediaFocusControl`). **Status:** PASS (2026-10-09)

### HIB-03 — First-run guide reaches the right screens (permissions, autostart, pairing)
- **Setup:** a fresh install on the Infinix and on a Samsung (no OEM freezer); built only after the owner approves the guided first-run flow.
- **Steps:** follow the guide: notifications, battery exemption, the OEM autostart screen (Infinix only), pair a first device with a code.
- **Pass:** each step opens the right screen or is skipped cleanly where the phone has none; no crash if the OEM activity is missing; pairing completes.
- **Source:** deck slide 11 "First-Run Guide". **Status:** TODO (the flow does not exist yet; only the Settings toggle does)

### HIB-04 — Does a Companion Device Manager association keep Flash running with the screen off? (experiment)
- **Setup:** a throwaway build that associates the Infinix with a Bluetooth device (a spare phone or earbuds) through the Companion Device
  Manager and holds the three `REQUEST_COMPANION_*` permissions; Hiber active; 10 minutes with the screen off.
- **Steps:** as HIB-02 (a message every 30 s from the other phone, read `Hiber` lines).
- **Pass:** a number for messages delivered (of 20) and for `freeze uid` lines, compared with the same build without the association.
  Worth keeping only if it clearly beats 4 % (EXP-002) and the user can be asked to pair a device.
- **Source:** platform notes 2026-10-02 (b). **Status:** TODO

## 4p. Hotspot client isolation (owner report 2026-10-02, FO-06)

Nothing here was run. Source: `docs/FUTURE-OPTIMIZATION.md` FO-06 and the ERROR entry of 2026-09-30.

### HOT-01 — Which hotspot hosts isolate their joined phones?
- **Setup:** three phones (A, B and a host H). Repeat with H = the Infinix, then H = a Samsung, then H = a laptop hotspot if available.
- **Steps:** join A and B to H's hotspot. On A run `adb shell ping -c 3 <B's IP>` and `adb shell ping -c 3 <H's gateway IP>`; the same from B. Open
  Flash on A and B and note whether each sees the other under Nearby and whether Connect by IP works.
- **Pass:** a table per host make: A to B, B to A, A to H, H to A (ping and Flash). The matrix is the result; no pass/fail on the phones.
  Record it in `logs/experiments.md` and in MEAS-07's "Android hotspot with 2+ clients" row.
- **Source:** FO-06. **Status:** TODO

### HOT-02 — Does a local-only hotspot avoid the isolation?
- **Setup:** a throwaway build that calls `startLocalOnlyHotspot` on the Infinix and shows the network name and password; A and B join it by hand.
- **Steps:** as HOT-01 with the local-only hotspot as H.
- **Pass:** A and B can ping each other and Flash finds the peer; or it does not, and that is written down (then option 4 of FO-06 is dead for Infinix).
- **Source:** FO-06 option 4. **Status:** TODO

### HOT-03 — Which of our phones support Wi-Fi Aware?
- **Setup:** each test phone.
- **Steps:** `adb shell pm list features | findstr -i aware`; in a throwaway build call `WifiAwareManager.isAvailable()` with the hotspot on and off.
- **Pass:** a list of phones with `android.hardware.wifi.aware` yes/no, and whether availability changes while a hotspot is running.
- **Source:** FO-06 option 2. **Status:** TODO

## 4q. In-call control dock: icons, state and motion (UI-050e, 2026-10-02)

Built and unit-tested 2026-10-02 (`FlashCallControlDockTest`, `FlashCallControlDockRenderTest`); rendered in a Skia scene on the desktop JVM only.
Nothing here has been seen on a phone. Run each on the HIGH tier, then repeat the "no animation" checks with the performance mode pinned to MEDIUM and LOW
(Settings, performance mode).

### CALLDOCK-01 — Do the new glyphs read correctly on a real screen?
- **Setup:** two phones, a video call, then an audio call; light and dark theme.
- **Steps:** look at the dock in each state: mic live / muted, video on / off, speaker / earpiece, camera off with Flip dimmed, End.
- **Pass:** the mic shows a microphone (not a bell), muted shows the slash; video shows a video camera and off shows the slash; Flip reads as a flip;
  End is a handset on its back (not "blocked"); each toggled state is the inverted solid button plus the new label.
- **Source:** UI-050e. **Status:** TODO

### CALLDOCK-02 — HIGH tier: the motion plays and feels right
- **Setup:** a phone on HIGH, video call.
- **Steps:** tap Mic, Video, Flip, Route, hold End (do not release off the button). On the ringing screen leave the call ringing for 10 s.
- **Pass:** Mic / Route glyph pops and a ring leaves (live) or collapses (muted); Video opens like an eyelid; Flip makes a half turn per tap; End tips
  while held; the Accept handset swings for about half a second every ~2.5 s. No dropped frames (note any), no leftover ring.
- **Source:** UI-050e. **Status:** TODO

### CALLDOCK-03 — MEDIUM and LOW: no animation, same information
- **Setup:** the same phone with the performance mode pinned to MEDIUM, then LOW (or the rugged handset on LOW).
- **Steps:** repeat CALLDOCK-02's taps; ring a call for 10 s.
- **Pass:** every glyph swaps instantly, no ring, no spin, no tip, no wiggle loop, the dock is opaque; the haptic tick still fires; every label and
  description is unchanged.
- **Source:** UI-050e, `FlashPerformanceMode` (reduceMotion / minimalChrome). **Status:** TODO

### CALLDOCK-04 — TalkBack
- **Setup:** TalkBack on, active video call.
- **Steps:** swipe through the dock; toggle each control.
- **Pass:** each control is read once, as the action ("Mute microphone", "Turn camera off", "Switch to earpiece", "End call"); after a toggle the
  next focus reads the opposite action; Flip is announced as disabled while the camera is off.
- **Source:** UI-050e. **Status:** TODO

### CALLDOCK-05 — Five slots fit a small screen
- **Setup:** the smallest handset available (the rugged 480x640 one if possible) and a desktop window at the 640x480 dp minimum; video call.
- **Steps:** open the call; look at the dock and the labels.
- **Pass:** all five buttons and labels visible, no ellipsis on a label, no horizontal overflow.
- **Source:** UI-050e. **Status:** TODO

## 4r. In-call extras (UI-050f, ADR-067, 2026-10-02)

Built and unit-tested 2026-10-02 (`CallStatusBookTest`, `FlashCallStatusTest`, `CallFrameCodecTest`, `FlashCallAudioRoutingTest`,
`FlashCallExtrasTest`); compiled for Android and desktop. **Nothing has run on a device.** Use two builds that both have this change unless a
test says "old build" (an old build ignores the new frame). Repeat the visual checks on HIGH, then MEDIUM / LOW.

### CALLX-01 — Audio output list with a headset
- **Setup:** one phone with Bluetooth earbuds and, separately, wired headphones; a voice call to a second device.
- **Steps:** with nothing connected tap the output button (it flips speaker / earpiece). Connect the earbuds: the button should name Bluetooth.
  Tap it: a list shows Earpiece, Speaker, Bluetooth. Pick each; speak and listen. Pick Bluetooth, then switch the earbuds off. Repeat with wired.
- **Pass:** the sound moves to the chosen output each time; the button label and glyph follow; switching the earbuds off drops back to the
  earpiece (not silence) and the list loses the entry; `adb logcat -s FlashCallAudioRouter` shows `route=... chosen=...` lines and "route pick ... is gone".
- **Source:** ADR-067 item 5. **Status:** TODO

### CALLX-02 — Remote mic / camera badges (1:1 and group)
- **Setup:** two devices (1:1), then three (group video).
- **Steps:** the other device mutes, turns the camera off, and back on, in turn.
- **Pass:** a mic-off badge appears and clears under the name; with the camera off the avatar and "<name>'s camera is off" cover the video and clear
  when it is back; in a group the tile word and badge follow. A joiner who connects after the mute still sees the right state within a second.
- **Source:** ADR-067. **Status:** TODO

### CALLX-03 — Raise hand and reactions
- **Setup:** two devices, then three.
- **Steps:** More, Raise hand on one; the others look. Send like, love, wow, and tap one repeatedly and fast.
- **Pass:** a hand badge shows on the sender's tile or under the name and clears on lowering; each reaction appears on every screen with the
  sender's name, floating at HIGH and as a still stack on MEDIUM / LOW; fast taps produce roughly one per 400 ms, not a flood; a replayed frame
  never shows twice.
- **Source:** ADR-067 items 1, 3. **Status:** TODO

### CALLX-04 — Data saver, 1:1
- **Setup:** two phones, a video call, a data counter on the saver's phone.
- **Steps:** More, Data saver on the first phone; wait 30 s; look at the second phone's note; turn it off.
- **Pass:** the first phone shows "Video paused" and the pill; its inbound video rate drops to ~0 (call stats) while audio continues; the second
  phone shows the "on data saver" note and its own video still shows locally; turning it off restores video within a few seconds.
- **Source:** ADR-067 item 4. **Status:** TODO

### CALLX-05 — Data saver, group
- **Setup:** three or four devices, a group video call.
- **Steps:** one device turns on data saver; the others keep video among themselves.
- **Pass:** the saver receives no video (tiles show avatars), audio from everyone continues, the others' video to each other is unaffected;
  turning it off re-requests video.
- **Source:** ADR-067 item 4. **Status:** TODO

### CALLX-06 — Picture-in-picture
- **Setup:** an Android 12+ phone and an Android 8-11 phone if available; a 1:1 video call.
- **Steps:** press Home during the call; return; use More, Picture-in-picture; resize the window; end the call while in PiP.
- **Pass:** on 12+ the call shrinks to a window showing the remote picture (or the avatar) with no controls, video keeps flowing, returning
  restores the full screen with the call intact and no black surface; on 8-11 the More row does the same; no crash and no activity restart
  (`adb logcat` shows no `onCreate` on entering PiP). Note any Samsung / Transsion difference.
- **Source:** ADR-067 item 6, platform notes. **Status:** TODO

### CALLX-07 — Keep screen on during video
- **Setup:** a phone with a short screen timeout (15 s); a video call.
- **Steps:** leave the phone untouched for 60 s. Then end the call and wait.
- **Pass:** the screen stays on for the call, and times out normally after it ends.
- **Source:** ADR-067 item 6. **Status:** TODO

### CALLX-08 — Proximity screen-off
- **Setup:** a phone with a proximity sensor; a voice call on the earpiece.
- **Steps:** hold the phone to the ear; take it away; switch to speaker and hold it near; start a video call and hold it near; connect earbuds.
- **Pass:** the screen turns off against the ear and on when taken away on the earpiece in a voice call only; not with speaker, a headset or video;
  the lock is released when the call ends (screen behaves normally). Note a phone without the sensor does nothing.
- **Source:** ADR-067 item 6. **Status:** TODO

### CALLX-09 — Mirror my video
- **Setup:** a phone with a front camera, a video call.
- **Steps:** More, Mirror my video on and off; swap the preview to the main tile (tap it) and repeat.
- **Pass:** only the local preview flips left-to-right, in the corner and in the main tile; the other person's view of you is unchanged.
- **Source:** ADR-067. **Status:** TODO

### CALLX-10 — Connection chip and Verified shield
- **Setup:** two paired phones on one Wi-Fi, then on one phone's hotspot; also one unpaired device if a call can be made (otherwise skip).
- **Steps:** look at the chip in the first 10 s and during a good and a degraded link (move away from the router).
- **Pass:** "Local network" with a dot that is green on a quiet LAN, amber or red when RTT / loss rise (record the RTT / loss at each colour:
  these are the first-guess thresholds 60 / 200 ms and 2 / 8 %); the "Verified" shield shows for a paired 1:1 peer. Record the numbers for `MEAS-*`.
- **Source:** ADR-067 item 7. **Status:** TODO

### CALLX-11 — Dock fits and the More panel on small screens, desktop included
- **Setup:** the smallest handset (480x640), a 360 dp phone, and the desktop at its minimum window.
- **Steps:** video call (six buttons) and voice call (four); open the output list and More.
- **Pass:** no overflow or ellipsised label, buttons shrink rather than wrap, the panels fit and scroll-free content is fully visible, the close glyph
  and tapping the dim both close; on desktop the output button stays the speaker toggle (no list).
- **Source:** UI-050f. **Status:** TODO

### CALLX-12 — Old build compatibility and TalkBack
- **Setup:** one build with this change, one without; TalkBack on the new one.
- **Steps:** call between them; mute, raise hand, react on the new one. With TalkBack, swipe through the dock and panels and toggle each.
- **Pass:** the call works exactly as before, the old build shows nothing new and logs no error for the `status` frame; with TalkBack each control
  is read once as an action, switches read on / off, and a reaction is announced as "<name> reacted: <kind>".
- **Source:** ADR-067 item 1. **Status:** TODO

## 4s. Feature-audit checks (docs/audit/2026-10-02-feature-completeness-audit.md, 2026-10-02)

Owed by the audit: the findings were read from code, **nothing was run**. Each test confirms or refutes one finding; a FAIL on the "expected
good" side becomes an ERROR entry (section 35 rule 3). Fixes are not started.

### FA-01 - Whole-file verification on every host (FA-1, ADR-068, ERROR-098)
- **Status of the code:** fixed 2026-10-02, unit-tested, **not device-verified**. This test now checks the FIX, not the defect.
- **Setup:** a phone and the Windows desktop; a 50 MB file; a hex editor. Run once phone to desktop, once desktop to phone, once phone to phone.
- **Steps (a, healthy):** send the file normally; compare the received file's SHA-256 with the original.
- **Steps (b, damaged):** start the transfer, stop the **receiving** app mid-way, flip one byte inside the partial file in the receiving app's
  `FlashReceived/<transferId>/` folder, restart the app and let the transfer resume to the end.
- **Pass (a):** the transfer completes, the hashes are equal, the row reads "Verified", logcat / desktop log shows `wholeFile=MATCH`.
- **Pass (b):** the receiver's row reads **Failed** with "The file arrived damaged and was discarded. Try again to receive it afresh.", the file is gone
  from the folder, logcat shows `wholeFile=MISMATCH`; the **sender's** row reads Failed with "The other device reports the file arrived damaged...";
  then Retry on either side sends the whole file again and ends Verified with an equal hash. Note whether Retry works from the receiver, the sender or both.
  On the desktop, which keeps no chunk state across a restart, step (b) needs the app to stay up: pause the transfer, damage the file, resume.
- **Fail:** any "Verified" label on a damaged file, a surviving damaged file, or a Retry that finishes instantly without resending.
- **Source:** FA-1, ADR-068. **Status:** TODO

### FA-02 - Out of space (FA-2, ADR-069, ERROR-099)
- **Status of the code:** fixed 2026-10-03, unit-tested, **not device-verified**. The original audit expectation was "accepted, then fails mid-way with an exception text".
- **Setup:** a phone (or a small desktop volume) with a few MB free; a sender with a larger file. Run phone to phone, and phone to desktop on a nearly full volume.
- **Steps:** send, then Accept on the receiver (also once with auto-accept on, if the setting exists). Also: with free space just above the file size, accept and
  complete; and a resumed transfer with most of it already written while space is tight.
- **Pass:** the receiver's row turns **Failed** at once with "Not enough free space to receive this file. It needs X and only Y is available...", no file or partial
  folder is left under `FlashReceived/`, logcat shows `inbound refused ... needed=... free=...`; the sender's parked transfer ends (record exactly what its row says: expected
  "cancelled" without the reason). Check that "only Y" matches Settings > Storage within a few MB. The exact-fit and resume cases are admitted and finish.
- **Fail:** the offer is accepted and fails mid-write, a wrong free figure, a refusal when space was enough, or a sender row stuck waiting.
- **Source:** FA-2, ADR-069. **Status:** TODO

### FA-03 - Failure wording (FA-3, ADR-069, ERROR-099)
- **Status of the code:** fixed 2026-10-03, unit-tested, **not device-verified**.
- **Steps:** provoke (a) the source file deleted or its permission revoked while sending, (b) the peer leaves Wi-Fi mid-transfer, (c) cancel by the other side,
  (d) the peer app force-stopped mid-transfer, on both the sender and the receiver row.
- **Pass:** every Failed row reads a plain sentence from `TransferFailureText` ("The file could not be read...", "The connection to the other device was lost...",
  "The other device cancelled the transfer.", or the generic "The transfer stopped unexpectedly. Try again."); none shows `source length mismatch`, `all channels failed`,
  an exception class or a number-heavy string. Record each string and whether it matched the situation (the generic one is acceptable but note when it appears: that is a
  reason to add a mapping). logcat has the raw reason under `TRANSFER ... transfer failed`.
- **Source:** FA-3, ADR-069. **Status:** TODO

### FA-04 - Restart during a transfer (FA-4)
- **Setup:** two phones, a 500 MB file.
- **Steps:** at 40 %, force-stop the **sender** app; reopen it. Repeat force-stopping the **receiver**.
- **Pass (audit expectation = defect):** the Transfers screen lists the earlier transfer or not (record which); the sender can or cannot resume
  without picking the file again (record which); the receiver's partial progress is or is not reused when the file is sent again.
- **Source:** FA-4. **Status:** TODO

### FA-05 - Multiple files and a folder from the app (FA-5)
- **Steps:** in the attach picker on Android and desktop try to select 3 files at once; try a folder. Then share 3 files from the Android gallery
  to Flash.
- **Pass (audit expectation = defect):** the picker takes one file; the share target takes all three. Record what the chat shows for the three.
- **Source:** FA-5. **Status:** TODO

### FA-06 - Empty file (FA-6, ADR-069, ERROR-099)
- **Status of the code:** fixed 2026-10-03, unit-tested, **not device-verified**. The audit expectation was a Failed or stuck-Queued transfer with a technical message.
- **Steps:** create a 0-byte file and send it from Android (from the picker and from the system share sheet) and from desktop. Also send a file from a provider that may
  not report a size (a cloud-drive or "recent" document), and a normal file.
- **Pass:** the 0-byte file shows a **Failed** row (Transfers list and the chat bubble) reading "This file is empty (0 bytes), so there is nothing to send.", and the
  receiver is never asked; the unknown-size file is sent normally and completes with the right size; the normal file is unchanged. logcat shows `send refused ... reason=empty`.
- **Fail:** a Queued row that never moves, a technical message, a receiver offer for the empty file, or a wrongly refused real file.
- **Source:** FA-6, ADR-069. **Status:** TODO

## 4t. Discovery module review (ERROR-100, `docs/audit/2026-10-03-discovery-module-review.md`, 2026-10-03)

All fixes are unit-tested, none device-verified. Tools: the `Discovery sources:` line (DR5) in logcat / the desktop log shows which transport sees which peer and how
long ago; filter logcat on `MulticastTransport` and `DISCOVERY`.

### DISC-01 - The beacon survives a network change (B1)
- **Setup:** one phone and the Windows desktop on the same Wi-Fi; Flash running on both; discovery mode STANDARD.
- **Steps:** on the phone switch Wi-Fi off and on (or move it from the router to a hotspot and back). Wait 2 minutes without touching either app. On the desktop read the
  newest `Discovery sources:` line.
- **Pass:** the desktop still lists the phone, and its `multicast=[...]` entry for the phone shows an age under 30 s; the phone's log has `Forcing multicast rebind`.
  Before the fix the phone fell out of the desktop's multicast view after about 60 s.
- **Fail:** the phone is missing from the `multicast=` part or its age keeps growing.
- **Source:** ERROR-100 B1. **Status:** TODO

### DISC-02 - A changed address is shown (B5)
- **Setup:** as DISC-01, peer visible in Nearby.
- **Steps:** change the phone's address without restarting Flash (turn Wi-Fi off and on so DHCP hands out a different address, or renew the lease on the router).
- **Pass:** within about 30 s the desktop's Nearby entry shows the new address (or the connection re-dials the new one) without the entry disappearing and reappearing.
- **Fail:** the old address stays until Flash is restarted.
- **Source:** ERROR-100 B5. **Status:** TODO

### DISC-03 - A restarted peer does not flicker out (B3)
- **Setup:** phone and desktop paired and visible.
- **Steps:** force-stop Flash on the phone and open it again within a few seconds, three times.
- **Pass:** each time the phone reappears in the desktop's Nearby; after the final start it stays listed for at least 2 minutes with no `Lost` for it in the log while it is running.
- **Fail:** the phone disappears while it is running and only returns after another restart or network change.
- **Source:** ERROR-100 B3 (reproducing the name-conflict suffix on a device is not guaranteed; this is the closest ordinary route). **Status:** TODO

### DISC-04 - One browse loop in ECO after a restart (B4)
- **Setup:** an Android phone in ECO mode (20 s browse / 100 s idle), logcat open on `DISCOVERY`/`NsdTransport`.
- **Steps:** during an idle phase toggle Wi-Fi off and on (forces `restartBrowsing`), then watch 5 minutes.
- **Pass:** the number of `Scanning network` states stays at one per 120 s cycle; no second browse starts inside a scan window.
- **Fail:** scan states arrive more often than once per cycle after the toggle.
- **Source:** ERROR-100 B4 (no unit test exists for this one). **Status:** TODO

### DISC-05 - A flood of fake devices is bounded (B7)
- **Setup:** a phone with Flash running, a PC on the same Wi-Fi with Python.
- **Steps:** send 400 announcements with distinct device ids to `224.0.0.168:45823` (format: `MulticastProtocol.encode`; easiest is a short test harness reusing the repo's encoder).
  Check Nearby and logcat.
- **Pass:** Nearby never lists more than 256 spoofed devices, logcat shows exactly one `Multicast peer table full (256)` warning, the app stays responsive, and real peers that were already
  listed stay listed.
- **Fail:** the list keeps growing, repeated warnings, jank.
- **Source:** ERROR-100 B7. **Status:** TODO

### DISC-06 - Dual-stack peer resolves to IPv4 (B10)
- **Setup:** an Android 14+ phone on a router that gives IPv6 addresses; the desktop on the same router (dual-stack).
- **Steps:** open Nearby on the phone and read the desktop's address in the `Discovery sources:` line for the `NSD` transport.
- **Pass:** the address is IPv4 (`192.168.x.x`), and a transfer or chat connection to the desktop works.
- **Fail:** an `fe80::` address, or no connection. (The old code was never observed failing; this is a defensive change.)
- **Source:** ERROR-100 B10. **Status:** TODO

### DISC-07 - Does the multicast transport hear peers when NSD is idle on Android 14+? (B8, suspected)
- **Setup:** an Android 14+ phone (the Infinix is API 34) in ECO mode so that NSD's browse is stopped for the 100 s idle phase, the desktop announcing; screen on.
- **Steps:** watch the `Discovery sources:` line during an idle phase and note the age of the desktop under `multicast=`.
- **Pass:** the multicast entry's age stays under about 25 s through the idle phase (the beacon is heard without NSD browsing).
- **Fail:** the age grows through the idle phase and resets only when NSD browses again. That confirms B8: `AndroidMulticastSocketFactory` needs its own multicast lock on API 34+ (battery
  trade-off to decide with the owner).
- **Source:** ERROR-100 B8. **Status:** TODO

### DISC-08 - A multicast-only peer survives one lost datagram (B11)
- **Setup:** a network where NSD does not see the peer but multicast does (a hotspot that passes UDP multicast, or temporarily block mDNS 5353 on the router / firewall of one side).
- **Steps:** leave both apps running for 10 minutes; note any `Lost` followed by `Found` for the peer in the log.
- **Pass:** no Lost/Found pair for the peer while both are running. (Before the fix a single dropped announcement, a 40 s gap, caused one.)
- **Fail:** the peer flaps.
- **Source:** ERROR-100 B11. **Status:** TODO

## 4u. Transfer v2 / swarm / multi-file decision measurements (plan only, `docs/transfer/TRANSFER-V2-SWARM-AND-MULTIFILE-PLAN.md`, 2026-10-03)

Nothing is built. These are the measurements that decide whether the swarm (P5) and a transport spike (P6) are worth starting. Record each result in `logs/experiments.md`.

### SWM-01 - Group fan-out baseline today
- **Setup:** one sender phone and 3, 6 and (if available) 10 receivers on the **same router Wi-Fi**; a 100 MB file; same build everywhere.
- **Steps:** send the file to the group; note start, the time the last member completes, per-member completion times, sender CPU and battery drop, sender temperature.
- **Pass (measurement):** a table of N vs total time vs sender cost. The question it answers: does time grow with N-1 (sender-limited) or flatten (airtime / receiver-limited)?
- **Source:** plan section 4.1, FO-04. **Status:** TODO

### SWM-02 - Where the airtime goes
- **Setup:** as `SWM-01` with 6 receivers; one run with the sender next to the router, one with the sender far from it (weak signal).
- **Steps:** send; compare total time near vs far, and compare with the same file sent to one receiver.
- **Pass (measurement):** whether a slow sender link stretches the whole group send (that is the case where a swarm helps) and what the total is relative to N-1 x the one-receiver time.
- **Source:** plan section 4.1 (an unverified airtime argument). **Status:** TODO

### SWM-03 - Can members reach each other?
- **Steps:** repeat `HOT-01`..`HOT-03` (section 4p) with the aim of a **member-to-member** session: on a router, and on a phone hotspot with 3 phones joined.
- **Pass (measurement):** a yes / no per network type per phone model for direct member-to-member sessions. A swarm needs "yes"; a hotspot is expected to say "no" (client isolation).
- **Source:** plan section 4.2 and 4.3, FO-06, ERROR-088 / 095. **Status:** TODO

### SWM-04 - What the sender spends per recipient
- **Steps:** send 100 MB to one receiver on a router; capture sender CPU for (a) the normal build, (b) a debug build with per-chunk hashing timed, (c) a debug build with the FSEC layer disabled (test only, never shipped). Repeat the normal run to 3 receivers.
- **Pass (measurement):** the share of sender CPU in hashing, in the second encryption layer and in the file read, and how it scales with receivers. Decides whether plan stage 0 (hash once) is worth it.
- **Source:** plan section 2.1, 6.1, 7.1. **Status:** TODO

### SWM-05 - Swarm vs direct fan-out (only after P5 exists)
- **Pass:** the swarm finishes a 6-member send faster than `SWM-01`'s direct fan-out on the same network, a removed member stops being served within one request window, and the sender can leave after its two first hops. Not runnable yet.
- **Status:** BLOCKED (nothing built)

### TV2-01 - v2 pull transfer vs v1 push on one pair (only after P4)
- **Pass:** same 500 MB file, same pair, v2 within 5 % of v1 throughput, and a resume from a random position works. Not runnable yet.
- **Status:** BLOCKED (nothing built)

### TV2-02 - The EXP-001 follow-ups
- **Steps:** the three experiments EXP-001 listed and never recorded: 5 GHz router link; chunk-size sweep 64 / 128 / 256 KB; 2 and 4 real sockets (Android to Android) and Windows to phone.
- **Pass (measurement):** which of network / storage / CPU / TLS / hashing / protocol limits each pair (AGENTS section 23). Decides whether any transport work is justified.
- **Source:** EXP-001, plan section 7.2. **Status:** TODO

## 4v. Group secret membership, settings and swarm checks (design only, `docs/transfer/GROUP-SWARM-DESIGN.md`, 2026-10-03)

Nothing is built. These are the checks the design in that document will owe once each phase exists; `SWM-01`..`SWM-03` (section 4u) run now and decide whether the swarm phases happen. Record results in the Results log.

**Update 2026-10-04:** the owner made reliability the goal, so `SWM-01`..`SWM-05` no longer decide whether the swarm is built; they tune it (`docs/transfer/GROUP-SWARM-IMPLEMENTATION-PLAN.md` 1.2). The swarm checks of the implementation plan are in section 4w.

**Update 2026-10-04 (b):** the owner accepted the group id + secret (D1) and wants every member to receive regardless of pairing. Plan track GM (section 7B) now owes the `GSEC`/`GSET` checks below, with two changes:
- **Invites are links, not QR codes, in the first version** (plan O-14). QR waits for DR4.
- **The `RekeyBundle` became a signed rotation notice plus a secret handover over live sessions** (plan 5.7). Read "RekeyBundle" in `GSEC-02` and `GSEC-04` that way.

More membership checks are in section 4x (`GMB-01`..`GMB-14`).

### GSEC-01 - Join with the code, never paired (G1)
- **Setup:** 3 devices (two Android, one Windows) that have **never been paired** with each other; device A creates a group and shows the invite.
- **Steps:** B joins by QR, C joins by pasted link; both appear as members; send a group text, a file and start a group call from each.
- **Pass:** chat, file and call work between all three with no pairing; `1:1` chat to a group-only peer is **not** offered; the log shows `GS_` proofs with the group id only (no secret, no key material).
- **Source:** design 1.3, 1.5. **Status:** TODO (nothing built)

### GSEC-02 - Wrong or stale code refused (G1)
- **Steps:** a device with a wrong secret dials a member; a device with the previous epoch's secret dials after a rotation.
- **Pass:** both are refused with no group data exchanged; the stale-epoch device that is **not** on the roster gets no `RekeyBundle`.
- **Source:** design 1.3, 1.6. **Status:** TODO (built in GM-6, needs device run)

### GSEC-03 - Relay (man-in-the-middle) fails the proof (G1, mostly a unit/loopback test)
- **Pass:** a relay holding two TLS sessions between a member and a joiner cannot make `GS_PROOF` verify; replayed and reflected proofs fail.
- **Source:** design 1.3. **Status:** TODO (nothing built)

### GSEC-04 - Removal rotates the code (G1)
- **Setup:** group of 4, one member offline.
- **Steps:** admin removes member X and the app rotates the code; the offline member reconnects later through *another member*; X tries to rejoin with the old code.
- **Pass:** the offline member receives the `RekeyBundle` from the other member and is back in; X is refused and gets nothing sent after the removal; X keeps what it had already received (documented, not a failure).
- **Source:** design 1.6. **Status:** TODO (built in GM-6, needs device run)

### GSEC-05 - Join policy (G1, G2)
- **Steps:** with "admin approves", join from a new device with the code and no admin online, then bring an admin online; with "open with code", repeat.
- **Pass:** approve mode: the joiner stays `PENDING` and read-only until approval; open mode: the admin device signs the cert automatically when it is online; a leaked code alone admits nobody in approve mode.
- **Source:** design 1.4, 2.1. **Status:** TODO (nothing built)

### GSEC-06 - Group beacon in the discovery record (G1, optional)
- **Pass:** the 8-byte rotating tag appears and is matched on every discovery source (NSD, JmDNS, sweep) without the empty-TXT symptom; two devices not in the group cannot link a device to the group for more than ten minutes.
- **Source:** design 1.7. **Status:** TODO (nothing built)

### GSEC-07 - Old version meets a secret group (G1)
- **Pass:** a device without the capability sees "update Flash on that device" and no crash; existing 1:1 and legacy-group behaviour is unchanged (regression of `OLD-` tests).
- **Source:** design 1.4. **Status:** TODO (nothing built)

### GSEC-08 - Gate is evaluated per request (G1/G5)
- **Steps:** while a member is mid-transfer or mid-call, an admin removes it.
- **Pass:** its next request is refused within one request window and the call leg is dropped (this is the gap the design closes; the current gap is documented in AGENTS section 29).
- **Source:** design 1.5. **Status:** TODO (nothing built)

### GSET-01..GSET-04 - Group settings (G2)
- **GSET-01:** an admin changes a signed setting (join policy, serving allowed); every online member shows it within a few seconds; an offline member shows it after reconnecting; an older `settingsVersion` never overwrites a newer one. **Status:** TODO (GM-9 built and unit-tested in `GroupSettingsTest`, pending devices)
- **GSET-02:** a non-admin cannot change a signed setting (the control is hidden **and** a forged update is rejected). **Status:** TODO (GM-9 built and unit-tested in `GroupSettingsTest`, pending devices)
- **GSET-03:** device-local preferences (serve on/off, Wi-Fi-only, battery threshold, keep-available time) persist across restart and never appear in any frame. **Status:** TODO (GM-9 built and unit-tested in `GroupSettingsTest`, pending devices)
- **GSET-04:** "Change group code" shows the new invite, the old invite stops working, all online members stay connected. **Status:** TODO (built in GM-6, needs device run)

### SWM-06 - "Already have it" (G3)
- **Steps:** member A sends file F to the group; member B deletes nothing and later member C sends the same bytes.
- **Pass:** B shows "already on this device" and downloads nothing; the sent bytes counter on C shows no transfer to B; a different file with the same name is **not** treated as a duplicate.
- **Source:** design 3. **Status:** TODO (nothing built)

### SWM-07 - Availability and "You can go offline now" (G6)
- **Pass:** the sender sees the message only when every piece is held by at least one other online device; turning the sender off then does not stop the others from finishing; a stuck state appears when the last holder of a piece leaves and clears when it returns.
- **Source:** design 4.8. **Status:** TODO (SW-11 built and unit-tested in `FlashSwarmUiMathTest`, pending devices)

### SWM-08 - Cross-group privacy (G3/G5)
- **Pass:** a device in groups G1 and G2 that holds file X (announced only in G1) answers a G2 member's request for X's root with `REJECT(UNKNOWN)`.
- **Source:** design 3. **Status:** TODO (SW-4/SW-8 built and unit-tested in `SwarmEngineStepTest`, pending devices)

## 4w. Group swarm reliability checks (plan only, `docs/transfer/GROUP-SWARM-IMPLEMENTATION-PLAN.md`, 2026-10-04)

Nothing is built. Each check names the plan phase after which it can run. Common setup unless a check says otherwise:
- a v2 group (`g2-`) of the devices named, every device on the same build with the swarm switch on (it applies after a restart);
- capture logcat / the desktop log from **before** the send on every device, filtered on the `SWARM`, `TRANSFER` and `SERVICE` tags.

Record results in the Results log (AGENTS 35).

### SWM-09 - Half sent, sender goes offline, the others sync, the sender returns (SW-8; the owner's scenario)
- **Setup:** 4 devices, A = sender, B, C, D = members (at least one Windows); a 500 MB file on A.
- **Steps:**
  1. A sends the file to the group; B, C, D accept.
  2. When A shows about half delivered, turn A's Wi-Fi off.
  3. Wait until B, C, D stop moving; note each one's MB count.
  4. Wait 2 minutes, then turn A's Wi-Fi back on.
- **Pass:**
  - before waiting, B, C and D reach **the same** MB count (they exchanged the union);
  - each shows "Waiting for A…", and its log shows `SWARM: event=wait reason=WAITING_FOR_SENDER`;
  - **no** `event=request` lines appear while they wait;
  - after A returns, all three complete and the whole-file check passes;
  - A's logged upload total is at most about 1.2 x the file size.
- **Source:** plan 4.2, SIM-02, E-02. **Status:** TODO (SW-8 built and unit-tested in `SwarmInteropTest`, pending devices)

### SWM-10 - Sender offline before anyone got anything (SW-8)
- **Steps:** A sends to B and C, then goes offline (Wi-Fi off) before either accepts; B and C accept; after 2 minutes A comes back.
- **Pass:** B and C show "Waiting for A" and send no requests while waiting; both complete after A returns.
- **Source:** E-01, SIM-03. **Status:** TODO (SW-8 built and unit-tested in `SwarmEngineStepTest`, pending devices)

### SWM-11 - The sender's cancel stops it everywhere, including a member that was offline (SW-9)
- **Setup:** A, B, C, D; a 1 GB file.
- **Steps:**
  1. A sends. When B, C, D have some parts, turn D's Wi-Fi off.
  2. A taps Cancel on its bubble and confirms "Cancel for everyone".
  3. After 1 minute turn D's Wi-Fi on, with A still **offline** (only B and C online).
- **Pass:**
  - B and C show "Cancelled by A" within a few seconds and their partial files are gone;
  - D shows "Cancelled by A" after reconnecting, and **its log shows the tombstone applied before any `event=request`** for that file;
  - a member that had already completed keeps its file (O-2) and never serves it again for this message.
- **Source:** plan 4.3, E-39, SIM-08. **Status:** TODO (SW-9 built and unit-tested in `SwarmCancelLifecycleTest`, pending devices)

### SWM-12 - A receiver's own cancel affects only itself (SW-9)
- **Steps:** A sends to B and C; B taps Cancel on its bubble.
- **Pass:** B shows Cancelled and its partial file is gone; C completes; A still shows C delivered; A gets no cancel.
- **Source:** E-42. **Status:** TODO (SW-9 built and unit-tested in `SwarmCancelLifecycleTest`, pending devices)

### SWM-13 - The sender is killed or rebooted mid-send (SW-10)
- **Steps:**
  1. A (Android) sends a 1 GB file picked through the system picker.
  2. At about 30 %, force-stop Flash on A; restart it.
  3. Repeat with a reboot of A.
  4. Repeat after deleting the file on A (E-19), then pick the same file again (O-3).
- **Pass:**
  - after the restart and the reboot, A serves again without any user action, and B and C complete;
  - with the file deleted, B and C complete what the group holds, the rest ends "A's file is no longer available", and A sees
    "Pick the file again to keep sharing";
  - picking the same file resumes serving (`SOURCE_STATUS(RESTORED)` in A's log).
- **Source:** E-19, E-21, E-22. **Status:** TODO (SW-10 built and unit-tested in `SwarmWaitReasonRecoveryTest`, pending devices). **2026-10-06:** the restart path itself did not exist until ERROR-102 (item 1) and is now implemented and unit-tested; this test is the first device proof.

### SWM-14 - A receiver is killed, rebooted or updated mid-download (SW-10)
- **Steps:** while B downloads, force-stop B; restart; later reboot B; later install a newer build on B mid-download.
- **Pass:**
  - each time, B continues from its persisted parts: its log shows the restored piece count, not 0;
  - the whole-file check passes at the end;
  - no part is downloaded twice beyond what was not yet synced (at most one second's worth).
- **Source:** E-29, E-32, E-33, INV-4. **Status:** TODO (SW-10 built and unit-tested in `RoomSwarmStateStoreTest`, pending devices)

### SWM-15 - A member removed mid-download (SW-9)
- **Steps:** while D downloads from B and C, the owner removes D from the group.
- **Pass:**
  - D's next request is refused (`REJECT(NOT_MEMBER)` in B's or C's log);
  - D shows "You are no longer in this group" and its partial file is gone;
  - B and C never send D a piece after the removal.
- **Source:** E-34, SIM-07, INV-3. **Status:** TODO (SW-9 built and unit-tested in `SwarmHostLifecycleTest`, pending devices)

### SWM-16 - Mixed versions (SW-8)
- **Setup:** A, B on the swarm build; C on the previous release (no `sw1`).
- **Pass:**
  - C receives the file through today's direct push from A;
  - B never sends C a swarm frame (C's log has no unknown-frame warnings);
  - chat and calls between all three work as before.
- **Source:** E-07, SIM-14, R9. **Status:** TODO (SW-8 built and unit-tested in `ZeroChangeProofTest`, pending devices)

### SWM-17 - Android's six-hour service limit pauses, never cancels (SW-9)
- **Setup:** an Android 15+ phone as A (sender) or as a downloader, plus one other member.
- **Steps:**
  1. Run `adb shell am compat enable FGS_INTRODUCE_TIME_LIMITS com.transfer.flash`.
  2. Run `adb shell device_config put activity_manager data_sync_fgs_timeout_duration 120000` (2 minutes).
  3. Start a large group send and put Flash in the background.
- **Pass:**
  - the log shows `Foreground service timeout reached` and **no** cancel or tombstone;
  - the rows show "Paused by Android; continues automatically";
  - opening Flash resumes the transfer, and every member completes.
  - Record how a service declared `connectedDevice|dataSync` is treated (the platform page does not say).
- **After the test:** reset with `adb shell device_config delete activity_manager data_sync_fgs_timeout_duration` and
  `adb shell am compat reset FGS_INTRODUCE_TIME_LIMITS com.transfer.flash`.
- **Source:** ripple 3, E-30, INV-10, developer.android.com/develop/background-work/services/fg-service-timeout (checked
  2026-10-04). **Status:** TODO (SW-9 built and unit-tested in `TimeoutStopPlanTest`, pending devices)

### SWM-18 - Not enough space, then space freed (SW-10)
- **Steps:** fill B's storage until less than the file size is free; A sends; B accepts; then delete something on B to free space.
- **Pass:**
  - B shows "Needs X, Y free" and does not fail;
  - after space is freed (next app open or within 15 minutes), B continues and completes;
  - mid-download filling behaves the same.
- **Source:** E-23, E-24, SIM-18. **Status:** TODO (SW-10 built and unit-tested in `SwarmWaitReasonRecoveryTest`, pending devices)

### SWM-19 - A corrupt holder is detected and avoided (SW-10, needs a debug build flag that flips a byte in served pieces)
- **Steps:** turn the flag on for C; A sends to B, C, D.
- **Pass:**
  - B and D log hash failures against C, then a ban after 3 strikes;
  - both complete and pass the whole-file check;
  - no corrupt piece is ever written.
- **Source:** E-13, E-14, SIM-06, INV-2. **Status:** TODO (SW-10 built and unit-tested in `StrikeBookTest`, pending devices)

### SWM-20 - Windows as sender and as holder, including a restart (SW-8)
- **Steps:** Windows sends to two phones, and is quit and reopened mid-send; then a phone sends and Windows is a holder that serves the other phone while the sender is offline.
- **Pass:** every transfer completes after the restart (desktop swarm rows survive it, unlike desktop 1:1 rows today); the Windows holder serves the phone.
- **Source:** ripple 16, E-22. **Status:** TODO (SW-8/SW-10 built and unit-tested in `JvmPieceStorageTest`, pending devices)

### SWM-21 - ECO device downloads but never serves (SW-8)
- **Pass:** a device in ECO completes its download and its log has no `event=serve` lines; other members never request from it (its SUMMARY says `servingEnabled=false`).
- **Source:** E-10, D9, SIM-13. **Status:** TODO (SW-8 built and unit-tested in `SwarmHostLifecycleTest`, pending devices)

### SWM-22 - Phone hotspot with client isolation (SW-10)
- **Setup:** A runs the hotspot; B, C, D are its clients.
- **Pass:** every member completes (from whichever device it can reach); turning A off mid-send and back on behaves as `SWM-09` for whatever the members could exchange; **no speed claim**; record the time in `logs/experiments.md`.
- **Source:** E-08, plan 1.2 (D11 superseded), FO-06. **Status:** TODO (SW-10 built and unit-tested in `SwarmWaitReasonRecoveryTest`, pending devices)

### SWM-23 - Swarm off changes nothing (SW-8; run first)
- **Setup:** the swarm switch off on every device (and separately: the `sample:consumer` app, which never attaches).
- **Pass:** group sends, 1:1 sends, chat, calls and PTT behave exactly as on the previous build; no `caps` field in the HELLO log lines; no `SWARM` log lines.
- **Source:** R9, SW-8 task 13. **Status:** TODO (SW-8 built and unit-tested in `ZeroChangeProofTest`, pending devices)

### SWM-24 - What the sender sees (SW-11)
- **Pass:** "Delivered to k of n" counts correctly as members finish; "You can go offline now" appears only once every part is held by at least one other online device, and turning the sender off right after it appears does not stop the others from finishing.
- **Source:** plan 4.2, design 4.8, SW-11. **Status:** TODO (SW-11 built and unit-tested in `FlashSwarmUiMathTest`, pending devices)

### SWM-25 - The sender's file changed or deleted after half (SW-10)
- **Steps:** A sends; at about 40 % edit the file on A (or replace it with another file of the same name); separately repeat with deleting it.
- **Pass:** A never serves changed bytes (`SOURCE_STATUS(LOST, CHANGED)` in its log); members complete what the group holds and the rest ends with the named sentence; nobody ends with a file that fails the whole-file check.
- **Source:** E-19, E-20, SIM-20. **Status:** TODO (SW-10 built and unit-tested in `SwarmWaitReasonRecoveryTest`, pending devices)

### SWM-26 - Long run with churn (SW-10)
- **Setup:** 6 devices (Android and Windows), a 2 GB file.
- **Steps:** while it spreads, switch random members' Wi-Fi off and on every minute or two for 20 minutes; include the sender twice.
- **Pass:** all complete; whole-file checks pass; no `Failed` row; note any Transsion `Hiber` lines (E-31) separately.
- **Source:** E-04, E-06, SIM-05. **Status:** TODO (SW-10 built and unit-tested in `SwarmWaitReasonRecoveryTest`, pending devices)

### SWM-27 - A group call during a swarm (SW-10)
- **Steps:** start a group call among 3 members while a 1 GB group file spreads among them.
- **Pass:** call audio stays clear (no more dropouts than the same call without a transfer); the swarm logs the reduced slot count while the call is active and restores it after.
- **Source:** ripple 19, MEAS-*. **Status:** TODO (SW-10 built and unit-tested in `SwarmEngineStepTest`, pending devices)

### SWM-28 - Group send regression after the refactor (SW-1)
- **Pass:** on Android and on Windows, a file sent to a group of 3 arrives at both members exactly as on the previous build (bubbles, progress, accept, cancel from the sender's bubble).
- **Source:** SW-1. **Status:** TODO (SW-1 built and unit-tested in `GroupFileSenderTest`, pending devices)

### SWM-29 - Old and new builds after the seams (SW-2)
- **Pass:** between a device on the previous release and one on the SW-2 build: chat, a 1:1 file, a group file, a call and PTT all work; the new device's HELLO carries no `caps` while nothing is attached.
- **Source:** SW-2. **Status:** TODO (SW-2 built and unit-tested in `MagicFrameRouterTest`, pending devices)

### SW-4 Sans-IO Swarm Engine Verification (Unit & Property Tests)
- **Pass:** Pure state machine verified with table-driven tests (`SwarmEngineStepTest`, `PiecePickerTest`, `SourceSelectorTest`, `ServePolicyTest`, `RequestWindowTest`, `StrikeBookTest`, `WaitClassifierTest`), 1,000-seed property tests verifying all 7 invariants (`SwarmEnginePropertyTest`), and mutation checks on 4f (ServePolicy guards) and 4j (Cancel signature checks).
- **Source:** SW-4. **Status:** Unit & property verified (2026-10-04). No device checks claimed (device testing owed under SWM-06..SWM-27 in SW-7..SW-10).

### SW-6 Persistence Verification (Room Migration, DAO & State Store Tests)
- **Pass:** Schema version 7 (`SwarmContentEntity`, `SwarmTombstoneEntity`, `SwarmDao`), `STEP_6_7` in `FlashSchemaSteps`, `MIGRATION_6_7` in `FlashMigrations`, `FlashDatabaseJvmTest` round-trip and query verification, Room SQLite migration verification in `FlashJvmMigrationsTest`, and `RoomSwarmStateStoreTest` in `:core:engine`.
- **Source:** SW-6. **Status:** Unit verified (2026-10-04). No device checks claimed.

### SW-7 Storage I/O Verification (Unit & Functional Tests)
- **Pass:** `SourceHandle`, `PartialHandle`, `StorageFinalizeResult`, `PieceStorage` interfaces defined in `:core:swarm`; `JvmPieceStorage` and `AndroidPieceStorage` implemented in `:core:engine`. Positional reads, writes, sync, identity change detection, whole-file SHA-256 validation, name collision handling, and path traversal guards verified in `JvmPieceStorageTest`. Android SAF picker updated with `isPersistable`.
- **Source:** SW-7. **Status:** Unit & functional verified (2026-10-04). Device checks owed under SWM-13 (physical content-URI streaming and restart resumption on Android).

### SWM-RETRY-01 — Retry restores a failed swarm receive

- **Setup:** A Windows receiver with the failed row and its saved partial, or a test profile with an equivalent failed row. Use the refreshed signed or Windows build in `dist/2.3.2` containing `d2a5936b`. Run the same test profile on Android with a copy of the fixture when available.
- **Steps:** Open Transfers and press Retry. For a fixture with a corrupted piece inside the declared length, repeat while a holder is online.
- **Pass:** The saved valid file verifies and completes without downloading again. For the corrupted fixture the missing or damaged pieces are requested and the completed file matches its signed digest. The published file length matches the manifest.
- **Source:** [ERROR-1052](../../logs/errors.md#error-1052--swarm-receive-hashes-a-trailing-partial-file-suffix-and-retry-does-nothing).
- **Status:** TODO. The Windows storage and persisted Retry regressions passed on the host.

### SW-8 Driver and Host Integration Verification (Unit & Interop Tests)
- **Pass:** `SwarmDriver` actor, `FlashSwarm` facade, `SwarmHostBinding` with ports (`SwarmTransport`, `SwarmGroupContext`, `PieceStorage`, `SwarmStateStore`), `attachExternalRows` bridge in `RealFlashTransferRepository`, `attachSwarm` wiring in `FlashEngine`, `MagicFrameRouter` FSW1 routing, GM-5 `GroupGate` integration, `ZeroChangeProofTest` zero-overhead proof, and 3-peer multi-node swarm interop test in `SwarmInteropTest`.
- **Source:** SW-8. **Status:** Unit & interop verified (2026-10-04). Device checks owed under SWM-09, SWM-10, SWM-16, SWM-20, SWM-21, SWM-23.

### SW-9 Cancel Everywhere and Lifecycle Verification (Unit & Functional Tests)
- **Pass:** Cryptographic origin cancel propagation via signed `SwarmTombstone`, `CANCEL_ACK` tracking, `SUMMARY` tombstone gossip, delete-for-everyone integration, local recipient cancellation, removal/leave eviction, Android 15+ FGS timeout suspension without tombstones (`TimeoutStopPlanTest`), 15-minute background retention cleanup for expired records/orphaned `.part` files.
- **Source:** SW-9. **Status:** Unit & lifecycle verified (2026-10-04). Device checks owed under SWM-11, SWM-12, SWM-15, SWM-17.

### SW-10 Errors and Recovery Verification (Unit & Recovery Tests)
- **Pass:** Comprehensive recovery handling for all 7 `SwarmWaitReason` codes (`SwarmWaitReasonRecoveryTest`), wake-up wiring for network changes, peer sessions, incoming frames, background worker intervals, and storage space restoration. User-friendly sentence formatting in `TransferFailureText`, bad piece detection and peer banning in `StrikeBookTest`.
- **Source:** SW-10. **Status:** Unit & recovery verified (2026-10-05). Device checks owed under SWM-13, SWM-14, SWM-18, SWM-19, SWM-22, SWM-25, SWM-26, SWM-27.

### SW-11 UI & Availability Presentation Verification (Unit & Logic Tests)
- **Pass:** Component research doc `docs/ui/group-file-availability.md` (UI-055), mathematical calculations in `FlashSwarmUiMath` tested in `FlashSwarmUiMathTest`, receiver detail lines, sender "Delivered to k of n" and "You can go offline now", `FlashFileMessageCard` bubble badges, `FlashTransfersScreen` status lines (`FlashTransfersLogicTest`), notification origin cancel & detail lines, settings toggles for group file sharing in Android and Desktop hosts (`FlashSettingsLogicTest`).
- **Source:** SW-11. **Status:** Unit & logic verified (2026-10-05). Device checks owed under SWM-24, SWM-07.

### SWM-30 - Partial downloads survive an app restart (ERROR-102 item 2)
- **Steps:**
  1. B starts receiving a large file from A, then force-stop Flash on B at about 40 %.
  2. Restart Flash on B and open Transfers.
- **Pass:**
  - the `.part` file is still there (cleanup did not delete it) and the row shows the persisted progress, not 0;
  - B's log has `SWARM: restore done contents=1 ...` and `SWARM: restored root=... pieces=N/M`;
  - the download continues without any user action and completes with a matching file.
- **Source:** ERROR-102 items 1 and 2, plan R4, E-29. **Status:** TODO

### SWM-31 - The group's serve switches take effect (ERROR-102 item 3)
- **Steps:**
  1. In a group of three, B turns "serve to the group" off in this group's preferences.
  2. A sends a file; C starts, then B finishes.
  3. Repeat with an admin turning the signed group setting "swarm serving" off.
- **Pass:**
  - B (or everyone, for the signed setting) refuses to serve: the requester's log shows a `BUSY` reject and it takes the piece from another holder or waits;
  - turning the switch back on lets serving resume.
- **Source:** ERROR-102 item 3, GM-9, ADR-074. **Status:** TODO

### SWM-32 - ECO mode and calls throttle serving (ERROR-102 item 4)
- **Steps:**
  1. B is a holder. Switch B to ECO; C requests pieces from B.
  2. Back to STANDARD; start a group call involving B while C downloads.
- **Pass:**
  - within about 2 s of the mode change B rejects requests as `BUSY` (ECO) and resumes after;
  - during the call B's serve windows shrink (fewer slots) and recover after the call.
- **Source:** ERROR-102 item 4. **Status:** TODO

### SWM-33 - A cancel while the last piece is in flight, and a paired non-member (ERROR-102 items 6 and 8)
- **Steps:**
  1. A sends a small file; B starts; A deletes the message for everyone while B is on the last piece (repeat 5 times).
  2. Pair D with A and B but do not add D to the group; connect D while the group has swarm content.
- **Pass:**
  - B never ends with a completed file after the delete-for-everyone, and no `.part` file is left;
  - D's log shows no swarm `Summary`, and A's log shows `peer up peer=<D> deniedGroups=1`.
- **Source:** ERROR-102 items 6 and 8. **Status:** TODO

---

## 4x. Group membership by id + secret, implementation plan (`docs/transfer/GROUP-SWARM-IMPLEMENTATION-PLAN.md` section 7B)

GM-1 (cryptographic primitives), GM-2 (invite format & secret storage), GM-3 (proof exchange, `gs1`, membership frames), and GM-5 (group gate integration) are built and unit-tested. On 2026-10-04 the owner made two decisions:
- **every member of a group receives files, whether or not it is paired;**
- **groups get a group id + secret** (D1).

Track GM owes these checks, in addition to `GSEC-01`..`GSEC-08` and `GSET-01`..`GSET-04` (section 4v). Run them in the order of
plan GM-11. Record results in the Results log.

### GMB-01 - Files reach a member that is not paired with the sender (GM-5)
- **Setup:**
  - an existing v2 group of 3: A (the owner) is paired with B and with C;
  - **B and C are not paired with each other** (C is vouched to B).

  This works on today's groups; no secret is needed.
- **Steps:**
  1. B sends a photo and a 200 MB file to the group.
  2. C sends one back.
- **Pass:**
  - C receives B's files and B receives C's (bubbles, progress, Accept as configured).
  - Before GM-5 the log showed C left out of B's recipients. After GM-5 it does not.
  - Legacy `g-` groups behave exactly as before.
- **Source:** plan 5.7, GM-5, owner decision 1.3. **Status:** TODO (nothing built)

### GMB-02 - Group-only peers stay out of 1:1 (GM-5, GINV-8)
- **Steps:** with B and C from `GMB-01` (or a member that joined by invite):
  1. look for C in B's contacts;
  2. try a 1:1 message, a 1:1 call and PTT between them. Sending the 1:1 frame may need a debug build.
- **Pass:**
  - C is not a 1:1 contact and not a PTT recipient;
  - a 1:1 call is refused;
  - a forged 1:1 frame is dropped (a `CHAT` log line);
  - group chat, calls and files between them keep working.
- **Source:** plan ripple 36, D4. **Status:** TODO (nothing built)

### GMB-03 - A live group call leg ends when its member is removed (GM-5 task 6)
- **Steps:**
  1. Start a group call with 3 devices.
  2. An admin removes one participant during the call.
- **Pass:**
  - On every other device, the removed device's legs end within a few seconds, and the log names the reason "removed".
  - The others stay connected.

  This is the same check as the call part of `GSEC-08`.
- **Source:** plan ripple 46, AGENTS 29 gap. **Status:** TODO (nothing built)

### GMB-04 - Invite link round trip (GM-2, GM-4, GM-8, GM-10)
- **Steps:**
  1. On Android, A shares an invite to another app (for example a messaging app or notes). Tap it on Android phone D.
  2. On Windows, A copies the invite to the clipboard. Paste it on Windows E.
  3. Try a truncated link and an edited link.
- **Pass:**
  - D and E both open the join confirmation, with the right group name and inviter.
  - D and E reach A through the address hints (the log shows the hint dial). With A gone, they reach another discovered member.
  - A broken link shows "This invite is not valid" and stores nothing.
- **Source:** plan GM-2, GM-4, GM-8, GM-10, M-01, M-03. **Status:** TODO (GM-10 UI and deep link handling built & verified; ready for physical device test in GM-11)

### GMB-05 - Impostor at the inviter's id (GM-4, ripple 37)
- **Setup:** a debug device configured to answer as the inviter's device id with its own key, or a second install restored under
  the same id.
- **Pass:**
  - The joiner refuses it at TLS and shows M-04.
  - Afterwards, the trust store holds no TOFU pin for that id.
  - The real inviter works later.
- **Source:** plan ripple 37, named-dial TOFU trap. **Status:** TODO (nothing built)

### GMB-06 - Join while no admin is online, approved later by a co-owner (GM-4)
- **Setup:** a group with owner O, co-owner K (ADR-063) and member M. O and K are offline.
- **Steps:**
  1. Newcomer N joins with M's invite.
  2. Later, K comes online. O stays offline.
- **Pass:**
  - N shows "Waiting for an admin…".
  - M forwards the request to K when K appears.
  - K gets one notification and approves.
  - N becomes a member on M and K, and later on O.
  - N chats, calls and sends and receives files with all of them, with no pairing at all.
- **Source:** plan GM-4, M-07. **Status:** TODO (nothing built)

### GMB-07 - A member offline during a removal gets the new code from a non-admin (GM-6)
- **Setup:** a group of 4. Member Y is offline. The admin removes X.
- **Steps:**
  1. The admin goes offline.
  2. Y comes back and meets only member Z.
- **Pass:**
  - Y receives the rotation notice and the secret from Z. The log shows `GsSecret` with no secret bytes.
  - Y's chat never stopped (O-13).
  - An invite Y shares afterwards works, and an old invite is refused (M-06).
  - X never receives the new secret.
- **Source:** plan 5.7 rotation without sealing, GM-6. **Status:** TODO (built in GM-6, needs device run)

### GMB-08 - Two admins rotate at the same time (GM-6)
- **Steps:**
  1. Put the owner and a co-owner on separate network segments.
  2. Each removes a different member, or presses "Change group code".
  3. Reconnect them.
- **Pass:**
  - Every device ends on the same epoch and secret: the smaller `rotationId` wins, and the losing admin rotates once more.
  - Both removed members stay out.
  - Invites made after the merge work.
- **Source:** plan GM-6 task 5, M-16. **Status:** TODO (built in GM-6, needs device run)

### GMB-09 - An existing v2 group gets a secret (GM-7, O-11)
- **Setup:** a v2 group created on today's build. Every member is updated except one.
- **Pass:**
  - After the owner or a co-owner opens the app on the new build, "Invite people" becomes available to every member on the new
    build.
  - The member on the old build keeps chatting, calling and receiving files as before.
- **Source:** plan GM-7. **Status:** TODO (GM-7 built, unit/host-verified in GroupUpgradeTest; owed on physical devices)

### GMB-10 - A member on an old build trusts a member who joined by invite (GM-4 task 10, ripple 40)
- **Pass:**
  - The old-build member shows the new member in the roster, and exchanges group chat and calls with it.
  - Its log shows the vouch installed, and no `owner-not-paired` or `sender-not-member` refusal.
- **Source:** plan ripple 40, M-21. **Status:** TODO (nothing built)

### GMB-11 - The secret never appears in logs (GM-2, GINV-1)
- **Steps:**
  1. Run a full flow: create, invite, join, remove, rotate, handover.
  2. Copy the secret part of the invite.
  3. Collect `adb logcat` from every Android device, and the desktop log files.
- **Pass:**
  - Neither the secret (base64url or hex) nor the invite link appears in any log, crash report or notification.
  - `groupId` and `epoch` may appear.
- **Source:** plan GINV-1, AGENTS 24. **Status:** TODO (nothing built)

### GMB-12 - A removed device asks to rejoin under "open" (GM-4, GINV-5)
- **Steps:**
  1. Set the join policy to "open".
  2. Remove X.
  3. Give X a **new** invite, and X joins.
- **Pass:**
  - X is **not** admitted automatically.
  - Admins see the request, marked as previously removed.
  - X is admitted only after an explicit approval.
- **Source:** plan GINV-5, M-14. **Status:** TODO (nothing built)

### GMB-13 - Secret store lost on one device (GM-6, M-17)
- **Steps:** clear the app's key material the way a reinstall with restore, or a Keystore reset, would. GM-2 writes the exact
  procedure once the storage is known.
- **Pass:**
  - The device is still a member: chat, calls and files work (O-13).
  - For invites, it shows "Getting the group code…".
  - It gets the secret back from another member.
- **Source:** plan M-17. **Status:** TODO (built in GM-6, needs device run)

### GMB-14 - Invite sent inside a 1:1 Flash chat (GM-10, O-14, optional)
- **Pass:**
  - A `flash://g/...` link in a received 1:1 message shows a "Join" action, which opens the same confirmation as `GMB-04`.
  - A malformed link shows no action.
- **Source:** plan O-14, GM-10. **Status:** TODO (built in GM-10 via FlashInlineInviteCard; ready for physical device test in GM-11)

## 4ze. Swarm non-member frames and row naming (ERROR-110, ERROR-111, 2026-10-06)

### SWM-43 - A device outside the group is not counted
- **Setup:** swarm switch on, group of A (origin) and B; device C is paired with A but not in the group (or was removed from it).
- **Steps:** A sends a file to the group; leave C connected to A.
- **Pass:** A's log shows `dropped non-member ...` frames from C at most once a second, C is not in A's delivered set (the "safe to leave" line counts only B), and C gets no file.
- **Source:** ERROR-110.
- **Status:** TODO

### SWM-44 - The Transfers row names the group
- **Setup:** a group named "Family" with the swarm switch on.
- **Steps:** send a file to it, open the Transfers screen on both phones.
- **Pass:** the row on both says "Family" (never an id such as `g2-...`); after renaming the group and sending again the new name shows.
- **Source:** ERROR-111.
- **Status:** TODO

## 4zd. Swarm origin source lost (ERROR-109, 2026-10-06)

### SWM-40 - A deleted source is reported, not silent
- **Setup:** swarm switch on, origin A and members B, C connected, a 200 MB file on A.
- **Steps:** A sends; while B downloads, delete the file on A (file manager) before B finishes.
- **Pass:** B's log shows `Reject` with GONE (no repeated unanswered requests every few seconds), then B's row shows a "waiting for others / sender" line instead of a stuck percentage; C (which has all pieces) completes B's download if C finished first; A's log has `source status` signed once, not once per piece.
- **Source:** ERROR-109.
- **Status:** TODO

### SWM-41 - A member that was offline hears the loss
- **Setup:** as SWM-40; phone C offline during the delete.
- **Steps:** bring C online.
- **Pass:** C's row shows the origin cannot serve, with no request loop to A.
- **Source:** ERROR-109.
- **Status:** TODO

### SWM-42 - Restart keeps the loss
- **Setup:** after SWM-40, force-stop and reopen the app on A.
- **Pass:** A does not offer the lost pieces (`Summary` not complete in the log), B/C do not request them from A.
- **Source:** ERROR-109.
- **Status:** TODO

## 4zc. Swarm file offers and catch-up (ERROR-108, ADR-081, 2026-10-06)

### SWM-36 - A live swarm offer is accepted and the bubble follows the transfer
- **Setup:** swarm switch on for three phones in a v2 group, all connected, a 20 MB file.
- **Steps:** phone A sends the file. On phone B watch the bubble and the Transfers row; tap Pause then Resume on the bubble.
- **Pass:** B's bubble shows progress that matches the Transfers row; Pause / Resume on the bubble take effect on the row; the log has `SWARM announce root=... origin=false` on B and no `file offer dropped` line.
- **Source:** ERROR-108.
- **Status:** TODO

### SWM-37 - A member that was offline gets the file offer
- **Setup:** as SWM-36, phone C switched to airplane mode before A sends.
- **Steps:** A sends; B downloads; C comes back online.
- **Pass:** within about 10 s of C reconnecting, C shows a file bubble named like the file (not empty), and it downloads from A or B; the log shows the catch-up and `SWARM announce ... origin=false` on C.
- **Source:** ERROR-108, plan row 23.
- **Status:** TODO

### SWM-38 - A member relays the offer while the author is offline
- **Setup:** as SWM-37, but A leaves the network after B has finished; C returns.
- **Pass:** C shows the file bubble and downloads it from B alone; the bubble names A as the sender.
- **Source:** ERROR-108.
- **Status:** TODO

### SWM-39 - Upgrade keeps old rows
- **Setup:** an install with group chat history from the previous build.
- **Steps:** install this build over it and open a group.
- **Pass:** the app opens, old messages are intact, a new file send works (migration v10 -> v11).
- **Source:** ADR-081.
- **Status:** TODO

## 4zb. Swarm first contact (ERROR-107, 2026-10-06)

### SWM-35 - A fresh swarm send starts without a reconnect
- **Setup:** swarm switch on for the origin and two members, all connected, a v2 group, a file of 20 MB or more.
- **Steps:** origin sends the file; do not touch anything on the members; watch the member rows.
- **Pass:** each member row leaves 0 % within about 3 s and finishes; the log shows the member's `SWARM` request lines right after the announce line, with no reconnect and no second announce. Repeat once with the origin's Wi-Fi switched on a second after the send (a reconnect is not what starts it).
- **Source:** ERROR-107.
- **Status:** TODO

## 4zf. Join by invite and members-may-add (ERROR-112, ERROR-113, ERROR-114, 2026-10-06)

Capture before you start: export the logs on every device (the new `GROUP` lines show the proof result and each join step).

### GJOIN-01 - A device added by a plain member joins
- **Setup:** three or more devices in one v2 group; the admin turns "Members may add" on in the group settings. The device to add is paired with the member who adds it.
- **Steps:** on a plain member (not the admin) use Add members and pick the new device. Wait 30 s on the new device.
- **Pass:** the new device lists the group with its name and the full member list, with no `Group cert dropped ... reason=issuer` line in its log; the admin and the others show it as a member. With "Members may add" OFF, an add attempt by a plain member is refused.
- **Source:** ERROR-112.
- **Status:** TODO

### GJOIN-02 - Pasting an invite while already connected to the inviter
- **Setup:** desktop paired with and connected to the group's admin; another member's phone nearby.
- **Steps:** the admin copies the invite link; paste it on the desktop and press Join.
- **Pass:** the dialog closes at once; the desktop shows a message ("Connecting to inviter..." or the waiting-for-admin sentence) and does NOT open an empty chat titled with the group id; within 10 s the admin sees the request (members sheet and notification); the desktop log has an `Invite proof: ... result=` line and a join-request-sent line. After the admin approves, the group appears on the desktop with its name and members. Repeat with the joiner on a phone.
- **Source:** ERROR-113, ERROR-114.
- **Status:** TODO

### GJOIN-03 - Approval while the joiner is disconnected
- **Setup:** as GJOIN-02, request sent and visible to the admin.
- **Steps:** switch the desktop's Wi-Fi off; the admin approves; wait a minute; switch Wi-Fi on.
- **Pass:** the admin log shows the approval with the bundle not delivered; once the link is back the desktop joins within 30 s without the admin doing anything; no second notification appears on the admin. If it does NOT join, keep both logs: that is the unproven 09:34 case of ERROR-113.
- **Source:** ERROR-113.
- **Status:** TODO

### GJOIN-04 - An old invite link says it is out of date
- **Setup:** admin and a joiner that is not in the group; both online and connected.
- **Steps:** the admin copies an invite link, then uses "Change group code" (or removes a member). The joiner opens the OLD link and presses Join. Then the admin copies a fresh link and the joiner opens that.
- **Pass:** with the old link the joiner is told "This invite was replaced. Ask for a new one." within about 25 s (not "Connecting..." for ever), the admin gets no request, and the joiner log has `Invite can not complete: ... state=STALE`. With the new link the request reaches the admin and the join completes as in GJOIN-02.
- **Source:** ERROR-115.
- **Status:** TODO

### GJOIN-05 - The invite dialog names the inviter, the admin is warned about strangers
- **Setup:** one joiner that IS paired with the inviter and one that is NOT; an admin that is paired with only the first.
- **Steps:** open the same link on both joiners and read the dialog; both request to join; the admin opens the members sheet.
- **Pass:** the paired joiner's dialog says "You were invited by <the inviter's name>..."; the unpaired one says "You were invited to join ..." with no name. In the admin's sheet the paired requester shows "Requested to join - <time>" under the admin's own name for it; the unpaired one shows "Not paired with you, name chosen by the device - <time>" in the accent colour.
- **Source:** ADR-083.
- **Status:** TODO

### GJOIN-06 - A wrong device at the hinted address is turned away
- **Setup:** a joiner and an admin on one Wi-Fi; a third device (not in the group) that can take the admin's old IP address (stop the admin, give its address to the third device, or edit the link's hint to the third device's `ip:port`).
- **Steps:** the joiner opens the link and presses Join while the admin is offline.
- **Pass:** the joiner does NOT connect to the third device (log: certificate rejection / identity mismatch for the inviter id, no `Invite proof` with it), nothing is sent to it, and the status falls back to "Waiting for a member of <group> to be nearby." after 30 s. This is the case that was only verified by reading the code (the vouch installs the inviter's pin and the named dial checks it).
- **Source:** ADR-083, ERROR-115 notes.
- **Status:** TODO

## 4za. Ink launch splash (UI-056, ADR-080, 2026-10-06)

Built and unit-tested (`FlashLaunchSplashTest` 21/21). Desktop frames were rendered off-screen and checked by eye. Not device-verified.

### SPLASH-01 - Android cold start, light and dark
- **Steps:** Force-stop Flash, then open it with the system in light mode. Repeat in dark mode.
- **Pass:** The system splash colour matches the system theme. It fades into the Ink ground with no white or black flash. "Flash" is written stroke by stroke, then the bolt draws, fills and ripples, and the app fades in after about 3.5 s.
- **Source:** UI-056. **Status:** TODO

### SPLASH-02 - No replay on a warm return
- **Steps:** Open Flash, press Home, and reopen it. Also reopen it while the foreground service keeps the process alive after the task is swiped away.
- **Pass:** The splash does not play either time.
- **Source:** UI-056 (the gate is per process). **Status:** TODO

### SPLASH-03 - Rotation mid-splash
- **Steps:** Rotate the phone at about 1 s into the splash.
- **Pass:** The animation continues from the same moment. It does not restart and does not end early.
- **Source:** UI-056. **Status:** TODO

### SPLASH-04 - Setting off (Android and desktop)
- **Steps:** Turn off Settings > Launch animation, then cold start.
- **Pass:** No Ink splash appears. Android shows only the system splash until the engine is ready.
- **Source:** UI-056. **Status:** TODO

### SPLASH-05 - Answering a call or pressing PTT skips the splash
- **Steps:** With Flash not running, answer an incoming call from the notification. Then do the same with a PTT press.
- **Pass:** The call or PTT screen appears with no splash.
- **Source:** UI-056. **Status:** TODO

### SPLASH-06 - Slow device ceiling (Belfone)
- **Steps:** Cold start on the Belfone SCP810.
- **Pass:** The splash ends within 6 s even if the engine is still booting (ERROR-034 ceiling).
- **Source:** UI-056, ERROR-034. **Status:** TODO

### SPLASH-07 - Reduced motion
- **Steps:** Turn on Remove animations (or the LOW tier), then cold start.
- **Pass:** The finished frame shows still for about 0.8 s.
- **Source:** UI-056. **Status:** TODO

### SPLASH-08 - Desktop start, tray reopen, dynamic accent
- **Steps:** Start the Windows app. Hide it to the tray and reopen it. Switch the accent and cold start again.
- **Pass:** The splash plays once at start and not on the tray reopen. Clicks during it do nothing. The ink and bolt take the accent colour while the ground stays the same.
- **Source:** UI-056. **Status:** TODO

## 4y. UI polish and feature flows (`docs/ui/UI-POLISH-AND-FEATURE-ROADMAP-PLAN.md`, 2026-10-06)

Built and unit-tested in commonTest across `:ui:chat`, `:ui:callui`, and platform-shims. Device tests owed:

### UIP-01 — Native In-App Forwarding Sheet
- **Setup:** A conversation with messages on an Android phone or Desktop.
- **Steps:** Long-press or right-click any message, select "Forward". Verify search, selection up to 5 recipients (direct chats, groups, nearby peers), quote preview, and sending.
- **Pass:** Messages forward cleanly to all selected targets with quoted attribution.
- **Source:** Task 3.1. **Status:** TODO

### UIP-02 — Composer Attachment Pre-Send Staging Tray
- **Setup:** Chat conversation screen.
- **Steps:** Pick multiple files/images or capture a camera photo.
- **Pass:** Attachments appear in horizontal staging tray above composer; individual items can be removed; caption can be typed; clicking send dispatches files and text together.
- **Source:** Task 3.2. **Status:** TODO

### UIP-03 — Per-Conversation Shared Content Viewer
- **Setup:** Conversation with existing media, files, voice notes, and links.
- **Steps:** Open peer details / group members sheet -> tap "Shared Media & Files".
- **Pass:** 4 tabs display (Media 3-column grid, Files with extension badges, Audio with inline play, Links with jump-to-chat).
- **Source:** Task 3.3. **Status:** TODO

### UIP-04 — Pinned Messages Banner
- **Setup:** Conversation screen.
- **Steps:** Long-press message -> Pin. Tap pinned banner.
- **Pass:** Slim pinned banner renders below header; tapping smoothly scrolls to target message with 700ms pulse glow highlight; unpinning clears banner.
- **Source:** Task 3.4. **Status:** TODO

### UIP-05 — Real-Time Audio Speaking Ripple in Calling UI
- **Setup:** 1:1 and group audio/video call between two devices.
- **Steps:** Speak into the microphone and pause.
- **Pass:** Call avatar ripples dynamically with speech volume (silence rests at 1.0f..1.06f, speech expands to 1.22f); active speaker in group video displays pulsing accent border ring.
- **Source:** Task 3.5. **Status:** TODO

### UIP-06 — Swarm Transfer Block Availability Grid Map
- **Setup:** Active or completed swarm file transfer in a group.
- **Steps:** Tap "Show piece map" on file card or inspect in Adaptive Detail Pane.
- **Pass:** Micro-block matrix displays verified, in-flight downloading, peer available, and missing blocks accurately.
- **Source:** Task 3.6. **Status:** TODO

### UIP-07 — Voice Recording Gesture Physics
- **Setup:** Chat composer on phone.
- **Steps:** Hold mic button. Slide left toward trash; release past 100dp. Next recording, slide up to lock hands-free.
- **Pass:** Left-slide shows rubber-band resistance and morphs into trash can; upward slide locks into hands-free bar with pause/resume and send; red dot pulses.
- **Source:** Task 2.3. **Status:** TODO

### UIP-08 — Adaptive Detail Panes Redesign
- **Setup:** Desktop or tablet in expanded two-pane layout.
- **Steps:** Select an active or completed transfer and a peer.
- **Pass:** Modern cards display with category color badge, animated progress bar with shimmer, SHA-256 verification shield, and action dock.
- **Source:** Task 1.1. **Status:** TODO

### UIP-09 — Transfers Screen Refinements
- **Setup:** Transfers screen with multiple completed, failed, and cancelled transfers.
- **Steps:** Verify section separation. Tap "Clear history". Test bulk pause/resume.
- **Pass:** Cancelled transfers are in muted section without retry buttons; "Clear history" removes completed records; bulk pause/resume operates on all active transfers.
- **Source:** Task 1.2. **Status:** TODO

### UIP-10 — Bottom Nav Auto-Hide & Motion Physics
- **Setup:** Phone running chat list or transfers list.
- **Steps:** Scroll down quickly, then scroll up. Switch tabs. Reselect current tab.
- **Pass:** Bottom nav capsule hides smoothly on rapid downward scroll and re-enters on scroll stop / upward scroll; tab hop tilts ±5°; reselecting active tab emits pulse ring.
- **Source:** Tasks 1.4 & 2.5. **Status:** TODO

### Corrections of 2026-10-06 to the section 4y tests above (ERROR-116)
UIP-02 says a caption is sent together with the files: **obsolete in part**, captions are not built (ADR-085); the text goes as a separate message after the files. UIP-04 now covers several pins that survive leaving the chat (see UIP-12). UIP-05 now means the received audio level, see UIP-13. UIP-06 now reads real swarm state, see UIP-11.

### UIP-11 - Swarm piece map shows real state and appears only for a swarm
- **Setup:** A group of 3 devices with swarm on; one sends a 200 MB file. A second chat with a plain 1:1 file transfer.
- **Steps:** On a receiver, open the file card and the detail pane during the download and after it.
- **Pass:** The map appears only for the group file; blocks go from missing to available-on-peers to in-flight to verified as pieces arrive, in no fixed order; the holder count is the number of connected members that really have pieces; the 1:1 transfer shows no map; a finished file is all verified.
- **Source:** ERROR-116, `PieceBlocks`. **Status:** TODO

### UIP-12 - Pins are stored, several, and device-local
- **Setup:** A chat with 5 or more messages, on a phone and on the Windows app.
- **Steps:** Pin 3 messages. Tap the banner repeatedly. Leave the chat, reopen it, then restart the app. Unpin one from the banner. Check the other device.
- **Pass:** The banner reads "Pinned message 1 of 3" and each tap scrolls to the next and pulses it; the pins are still there after leaving and after a restart; unpinning removes only that one; the toast says "Pinned on this device"; the other device shows no pin; deleting the conversation and recreating it shows none.
- **Source:** ERROR-116, ADR-084. **Status:** TODO

### UIP-13 - 1:1 call ripple follows the peer's voice
- **Setup:** A 1:1 voice call between two devices.
- **Steps:** The peer stays silent with the mic on for 10 s, then speaks, then mutes.
- **Pass:** No speaking glow while the peer is silent; the glow appears within about one stats interval (up to 2 to 4 s) of speech and fades after; no glow while muted. Note the lag.
- **Source:** ERROR-116, `FlashCallStats.peerAudioLevel`. **Status:** TODO

### UIP-14 - Camera capture asks for permission and says when it fails
- **Setup:** Android phone with the CAMERA permission denied (App info, Permissions).
- **Steps:** Chat, Attach, Camera. Deny the prompt. Repeat and allow it, take a photo. Then disable the camera app if the phone allows it and retry.
- **Pass:** The system prompt appears; denial shows "Camera permission is required to take a photo"; allowing opens the camera and the photo lands in the staging tray; with no camera app the toast says so. Nothing happens silently. On Windows the Camera tile is not in the Attach sheet.
- **Source:** ERROR-116. **Status:** TODO

### UIP-15 - Forward to several chats and to a group
- **Setup:** Android phone, 3 direct chats and 1 group; a message in a fourth chat.
- **Steps:** Forward the message to two direct chats and the group; repeat on Windows.
- **Pass:** The text arrives once in each target (not repeated in one); the open chat does not move; the group target is a group message, not a pairing prompt; Windows forwards too.
- **Source:** ERROR-116, `sendTextTo`. **Status:** TODO

### UIP-16 - Settings search and reset; Transfers "Clear history"
- **Setup:** Settings screen with a few values changed; Transfers with finished and failed rows.
- **Steps:** Type "battery", then "videos", then nonsense. Reset to defaults. On Transfers, tap Clear history.
- **Pass:** Search shows only matching sections and rows and says when nothing matches; Reset is disabled at defaults and restores them when pressed; Clear history removes completed rows (also finished swarm rows), keeps Failed and running ones, and received files and chat bubbles remain.
- **Source:** ERROR-116. **Status:** TODO

### UIP-17 - Link tap opens the link
- **Setup:** A chat with an https link in a message.
- **Steps:** Shared content, Links tab, tap the link.
- **Pass:** The browser opens the link (no share chooser); a flash:// link that nothing handles shows "No app can open this link".
- **Source:** ERROR-116. **Status:** TODO

### UIP-18 - Unpaired group-call members show their roster names
- **Setup:** A group of 3 where A is not paired with C (C joined through B's vouch). A starts a group call.
- **Steps:** Read the participant list on A, and on C when it receives the invite from A.
- **Pass:** C shows as its group name on A, not "Member (xxxx)"; a paired member keeps the name it has in the contact list.
- **Source:** ERROR-116, `groupRosterNames`. **Status:** TODO

### UIP-19 - Bottom bar hides on a fast flick only
- **Setup:** Phone, a long chat list.
- **Steps:** Scroll slowly down by dragging, then flick fast down, then flick up slowly, then fast, then go to the top.
- **Pass:** A slow drag leaves the bar; a fast flick down hides it; a quick flick up shows it; the top always shows it. If the thresholds feel wrong, record the numbers (`FlashNavAutoHideMath`).
- **Source:** ERROR-116. **Status:** TODO

### UIP-20 - Detail-pane progress shimmer scales with speed
- **Setup:** Tablet or desktop two-pane layout, an active transfer.
- **Steps:** Open the transfer in the detail pane; compare a slow and a fast transfer; enable reduced motion.
- **Pass:** The bar shimmers faster at higher MB/s, matches the Transfers row, and is still with reduced motion.
- **Source:** ERROR-116. **Status:** TODO

### MIG-12 - Upgrade a v11 install to v12
- **Setup:** A phone with the previous build (schema v11) and some chats.
- **Steps:** Install the new build over it; open a chat; pin a message.
- **Pass:** The app opens with all chats intact (no crash on open) and the pin works.
- **Source:** ADR-084, `STEP_11_12`. **Status:** TODO

## 4zg. Group files in a star topology (ERROR-117, 2026-10-06)

### SWM-40 - A vouched member gets a swarm file
- **Setup:** 4 phones, swarm switch on everywhere. Group made by the admin A; B, C, D each paired with A only (not with each other). All connected.
- **Steps:** B sends a 20 MB file to the group.
- **Pass:** C and D show a file bubble named like the file and download it (from B or A); B's bubble goes DELIVERED; the log on C has `SWARM announce root=... origin=false` and no `SyncPush ... dropped`.
- **Source:** ERROR-117, ADR-086. **Status:** TODO

### SWM-41 - A vouched member that connects later is offered the file
- **Setup:** as SWM-40, but C is switched off (or its app killed) while B sends.
- **Steps:** B sends; start C again.
- **Pass:** within about 15 s of C connecting to B or A it shows the file bubble and downloads it. Log: catch-up, then `SWARM announce ... origin=false`.
- **Source:** ERROR-117. **Status:** TODO

### SWM-42 - A member without the swarm switch gets no unusable bubble
- **Setup:** as SWM-40, swarm switch off on D.
- **Steps:** B sends a file.
- **Pass:** D shows no bubble that waits for bytes forever (an offer it cannot use is ignored); A and C behave as in SWM-40. If D should see the file, that is the FO-04 decision, note what D shows.
- **Source:** ERROR-117. **Status:** TODO

### SWM-43 - Voice note reaches a member that was offline (signed group)
- **Setup:** v2 group, C offline.
- **Steps:** A records a voice note; bring C back.
- **Pass:** C shows the voice note row after catch-up and the log has no `SyncPush message dropped, no valid signature`.
- **Source:** ERROR-117 (a). **Status:** TODO

### GROUP-VOICE-01 — All online group recipients receive playable audio

- **Setup:** Three paired clients in the same group on LAN. Install the refreshed `dist/2.3.2` sender apps with `54a69dcb` and Windows installer fix `2457c0fa`.
- **Steps:** Send a short voice note from each host with both recipients connected. Open and play each received note. Repeat in a larger group when available.
- **Pass:** Each recipient sees one chat entry and receives verified, playable audio. The sender shows one entry, completes a distinct transfer for every recipient and logs no conflicting route claim.
- **Source:** [ERROR-1050](../../logs/errors.md#error-1050--one-group-recipient-gets-a-voice-message-without-its-audio).
- **Status:** TODO

### SWM-44 - Catch-up of a message from a faster clock
- **Setup:** v2 group of 3; set B's clock 3 to 4 s ahead of C's (manual time, automatic time off).
- **Steps:** B sends a text; C relays it to D (D offline when B sent, then back).
- **Pass:** no `no valid signature` line on D; the text appears on D. Restore automatic time afterwards.
- **Source:** ERROR-117 (b); if it passes with a clock more than 5 minutes off, record it (the clamp should then fail it, ADR-086 revisit). **Status:** TODO

### SWM-45 - Why a paired admin got a whole-file push instead of a swarm
- **Setup:** swarm on for all, sender paired with admin only, all connected.
- **Steps:** sender sends a 20 MB file; capture `adb logcat` on the sender and the admin from before the send.
- **Pass:** the admin shows `SWARM announce ... origin=false` (a swarm offer), not only `Data channel joined`. If the admin still gets a whole-file push, capture which `sw1` feature set the sender had for it (the cause is unproven).
- **Source:** ERROR-117 "Bug 3". **Status:** TODO

### SWM-46 - A fresh install has the swarm on, and an opt-out sticks
- **Setup:** install the current build on a phone that has never run it (or clear app data); touch no settings.
- **Steps:** open Settings, Swarm section and read the "Group file sharing" row. Then turn it off, force-stop, reopen, and read it again. Reproduce on Windows with a fresh `~/.flash/settings.properties`.
- **Pass:** on the fresh install the row is **ON** (owner decision O-8, 2026-10-19); the log header probe shows `swarm=true`. After turning it off and reopening it is still **OFF** and the probe shows `swarm=false` (the stored opt-out wins over the default; the default must not resurrect an opt-out).
- **Source:** owner decision O-8 (2026-10-19), ADR-070 Decision 7, SW-12. **Status:** TODO

### SWM-47 - A group file goes through the swarm on a fresh install without touching settings
- **Setup:** two phones and the Windows desktop, all fresh installs, one v2 group with all of them; nobody opens Settings.
- **Steps:** A sends a 20 MB file; keep C offline until A finishes, then bring C back.
- **Pass:** B and the desktop show a swarm offer (the availability/piece-map UI, `swarm.offer.in` in the log), not only a whole-file push, and C completes after catch-up (`SWM-37`-style). No `sw1`/FSW1 errors on any device. This is the default-on path of `SWM-36`..`SWM-39` (`SWM-45` explains a whole-file push). If it FAILS, the owner may turn the default back off.
- **Source:** owner decision O-8 (2026-10-19), SW-12. **Status:** TODO

### 4zzzzzzzz. Hub hardening round: hashed revocations, sealed mailbox, approver phone, DPAPI chat key (ADR-129..132, 2026-10-14)

All of this is unit-tested only. Nothing here has been run on a phone, a real hub for days, or a Windows profile with history.

#### RVH-01 - A revoked device sees its revocation through a v3 list
- **Setup:** current hub build, a phone with the current build enrolled.
- **Steps:** revoke the phone's device in the console; wait for the relay to drop it; watch the phone.
- **Pass:** the phone shows "your organisation removed this device" within about a minute; `GET /api/v1/revocations` shows `revokedDeviceHashes` and no readable device id.
- **Source:** ADR-129, FO-13. **Status:** TODO

#### RVH-02 - An older phone build against the new hub
- **Setup:** the phone build from before 2026-10-14 enrolled with the hub, then the hub updated.
- **Steps:** revoke that phone.
- **Pass:** the relay still closes the session (`REVOKED`); record whether the old app shows the notice or only fails to connect (an old client ignores a v3 list by design). Write the result into ADR-129.
- **Source:** ADR-129. **Status:** TODO

#### RVH-03 - `keytool revoke` then console install
- **Steps:** `keytool revoke` a delegation serial, install the file in the console (step-up).
- **Pass:** the hub accepts a v3 root-signed list; devices under that delegation are refused; a device revoked earlier by hash stays revoked.
- **Source:** ADR-129. **Status:** TODO

#### MBX-01 - Hub restart with legacy plain mailbox rows
- **Setup:** a hub database from before this change with queued messages for an offline phone.
- **Steps:** start the new hub; read the log; open the database (`sqlite3`): `SELECT sealed, count(*) FROM mailbox_envelopes GROUP BY 1`; then connect the phone.
- **Pass:** every row has `sealed=1`, the phone receives all messages intact and acknowledges them.
- **Source:** ADR-130, FO-15a. **Status:** TODO

#### MBX-02 - Restore the database without `data.key`
- **Steps:** copy the database to a fresh data directory with a new `data.key`; start the hub; connect a recipient with queued mail.
- **Pass:** the log says rows cannot be opened; the rows are NOT deleted; the hub keeps running; restoring the old `data.key` makes them deliverable again.
- **Source:** ADR-130. **Status:** TODO

#### CDK-01 - Desktop chat key migrates on a real Windows profile
- **Setup:** a Windows desktop install with chat history and the old plain `db-key.bin`.
- **Steps:** note `chat/db-key.bin` (64 hex characters); start the new build; open a conversation with history; inspect the file.
- **Pass:** history opens; the file now starts with byte `0x01` followed by binary data (not hex); a second start still opens the history.
- **Source:** ADR-132. **Status:** TODO

#### CDK-02 - A copied profile does not open
- **Steps:** copy the whole state directory to another Windows user (or another PC) and start Flash there.
- **Pass:** chat degrades with a log line about the key; the copied `db-key.bin` is NOT replaced; the original profile still works.
- **Source:** ADR-132. **Status:** TODO

#### APPR-01 - Bind an approver phone
- **Setup:** hub console in a browser with a console key; a phone enrolled with the admin role.
- **Steps:** Security -> Approver phone -> choose the phone, enter the current authenticator code, Bind.
- **Pass:** the card shows "Approver phone bound" and the phone's name; the audit log has `admin.approver.bind`; a wrong code is refused with the "not right" text.
- **Source:** ADR-131. **Status:** TODO

#### APPR-02 - Install a delegation with the phone
- **Steps:** start a delegation install in the console; the dialog shows six digits; on the phone open Settings -> Enterprise -> Approve admin requests.
- **Pass:** the phone lists the request with the same six digits and the sentence "Install the hub's signing delegation"; after Approve the console proceeds and the install succeeds; the audit log has `stepup.approval.accepted`.
- **Source:** ADR-131. **Status:** TODO

#### APPR-03 - Cancel and timeout
- **Steps:** start the same action, press Cancel in the console dialog; start again and let it run 6 minutes without approving.
- **Pass:** Cancel -> "Cancelled. Nothing was changed."; the wait ends with "Your phone did not answer in time"; nothing was installed; a stale request disappears from the phone's list.
- **Source:** ADR-131. **Status:** TODO

#### APPR-04 - A request someone else raised
- **Steps:** sign in as the same admin in a second browser and start a dangerous action there; compare the digits in each console with the phone's list.
- **Pass:** each request has its own digits; approving one does not approve the other.
- **Source:** ADR-131. **Status:** TODO

#### APPR-05 - The phone is revoked (fail closed)
- **Steps:** revoke the bound phone; try to create an administrator.
- **Pass:** the console says the approver phone is not available; nothing is created; the action does not go through without the phone.
- **Source:** ADR-131. **Status:** TODO

#### APPR-06 - Lost phone: remove it with a recovery code
- **Steps:** Approver phone -> Remove (lost phone) -> one recovery code; then bind a new phone.
- **Pass:** the code works once (the recovery-codes count drops by one); a wrong code is refused; afterwards dangerous actions need the browser key alone until a phone is bound again.
- **Source:** ADR-131. **Status:** TODO

#### APPR-07 - Replace the console key with the phone
- **Steps:** with a phone bound, "Replace" the browser key (Security -> key card) from a browser that has no key.
- **Pass:** the console asks the phone only (no browser-key prompt), then the recovery code rule still applies; a missing approval does not burn the recovery code.
- **Source:** ADR-131, ERROR-390. **Status:** TODO

#### APPR-08 - Replace the approver phone
- **Steps:** bind phone B while phone A is bound.
- **Pass:** phone A must approve (and the browser key confirm); phone B alone cannot take over.
- **Source:** ADR-131. **Status:** TODO

## 4zzzzzzzzzzzz Search — UI-023 / UI-024 upgrade (2026-10-20, ADR-218)

Built and unit-tested; **none of these have been run on a device**. Design: `docs/ui/search-ui.md`
"Upgrade 2026-10-20".

### SEARCH-01 — Find a file by its name from the chat list

- **Setup:** two paired phones (or desktop + phone). In a chat titled "Design Team" send a file named
  `Budget_Q4.pdf` (about 1 MB), then leave the chat and let the message be older than the visible
  preview.
- **Steps:** open the chat list, tap the search icon, type `budget`.
- **Pass:** a **Files** section appears with one row showing `Budget_Q4.pdf`, "Design Team", the
  sender's name and the time; the row is not duplicated in **Messages**; the result counter says
  "n results" matching the visible rows.
- **Source:** ADR-218, `MessageDao.searchMessages`, `RealFlashChatRepositoryTest.searchChats...`.
- **Status:** TODO

### SEARCH-02 — Find a word that only exists deep in a thread

- **Setup:** in a chat, send ~30 short messages, then one that says "the budget is approved", then
  ~30 more.
- **Steps:** search `budget` from the chat list.
- **Pass:** a **Messages** section row shows the sentence (not the chat's latest preview), with the
  sender and time; the chat row for that chat is absent unless the chat's own title/preview matches.
- **Source:** ADR-218.
- **Status:** TODO

### SEARCH-03 — Scope chips narrow and count correctly

- **Setup:** a history with (a) a chat whose title matches `budget`, (b) a text message matching it,
  (c) a PDF matching it, (d) a JPEG named `budget-photo.jpg`, (e) a message containing
  `https://example.com/budget`.
- **Steps:** search `budget`; read the chip row; tap each chip in turn.
- **Pass:** chips read All / Chats / Messages / Files / Media / Links. `Chats` shows only (a);
  `Messages` shows (b) and (e); `Files` shows (c) only; `Media` shows (d) only; `Links` shows (e)
  only. No row appears under a chip where it does not belong, and the bold/selected chip follows the
  tap with a tick haptic.
- **Source:** ADR-218, `FlashSearchResultMathTest`.
- **Status:** TODO

### SEARCH-04 — "See all" and the three-row preview

- **Setup:** a query with more than 3 matching messages in several chats.
- **Steps:** search; look at the Messages section; tap "See all"; then tap the "All" chip again.
- **Pass:** All shows at most 3 message rows plus "See all"; tapping it switches to the Messages chip
  with every hit; returning to All restores the 3-row preview; sections with ≤ 3 rows show no
  "See all".
- **Source:** `FlashSearchResultMath.SECTION_PREVIEW_LIMIT`.
- **Status:** TODO

### SEARCH-05 — Jumping to a hit, and Back afterwards

- **Steps:** search a term; tap a **message** row; then tap a **file** row; then press Back once.
- **Pass:** each tap opens the chat scrolled to that exact message with the pulse highlight, the
  search overlay is gone, and Back returns to the chat list (one press), not to the previous hit.
  Tapping two hits in the chat that is already open moves to the second message without a push
  animation and still needs one Back to leave.
- **Source:** ADR-218, `FlashNavigationLogicTest` target tests.
- **Status:** TODO

### SEARCH-06 — Recent searches persist and clear

- **Steps:** search `budget`, close search, search again and submit with the keyboard's Search key;
  kill the app from the recent-apps list; reopen and open search; then tap "Clear".
- **Pass:** the query appears once among the recent chips (not twice), survives the app kill, tapping
  a chip runs that search, and "Clear" removes the chips and they stay gone after another kill.
- **Source:** ADR-218, `RecentSearchDao`.
- **Status:** TODO

### SEARCH-07 — In-chat search finds files, captions and links

- **Setup:** in one chat send: a text "ship it", a file `invoice_2026.pdf`, an image with the caption
  "rooftop sunset", and a message containing `https://meet.example.com/abc123`.
- **Steps:** open the chat, tap search, type `invoice`, then `sunset`, then `abc123`, then `ship`.
- **Pass:** each query finds exactly the expected message; the counter reads `1 / 1`; a file-name or
  caption match highlights the message rather than nothing.
- **Source:** ADR-218, `FlashChatSearchHitsTest`.
- **Status:** TODO

### SEARCH-08 — The in-chat results drawer

- **Steps:** in a long chat search a common word (≥ 6 matches); tap the chevron next to the counter.
- **Pass:** a panel expands under the bar listing every match with sender, time and a highlighted
  snippet; it scrolls independently and caps at 320 dp so the thread stays visible; tapping a row
  jumps and highlights that message; the chevron rotates and collapses it; typing keeps the panel
  open; closing search collapses it.
- **Source:** ADR-218, `FlashChatSearchResultsPanel`.
- **Status:** TODO

### SEARCH-09 — In-chat scope chips

- **Steps:** with the same setup as SEARCH-07, search a term that matches both a message and a file
  name; tap Messages, Files and Links.
- **Pass:** the chip row reads All / Messages / Files / Links (no Chats, no Media); Files hides pure
  text matches; Links shows only matches inside a URL; the "n results" line follows the filter.
- **Source:** ADR-218, `ConversationSearchScopes`.
- **Status:** TODO

### SEARCH-10 — Shared content is searchable per tab

- **Setup:** a chat with ≥ 10 media items, files, voice notes and links.
- **Steps:** open the conversation menu → Shared content; type part of one file's name; switch tabs
  while the query is present; type a query with no match.
- **Pass:** the query stays across tab switches, each tab's count reflects the filter, the grid/list
  shows only matches, a no-match tab says "No <tab> matches \"q\"", and clearing the field (X)
  restores the full lists.
- **Source:** ADR-218, `FlashSharedContentSheet`, `FlashSharedContentMathTest` filters.
- **Status:** TODO

### SEARCH-11 — Desktop parity

- **Steps:** on Windows, run SEARCH-01, SEARCH-03, SEARCH-05 and SEARCH-08; use the mouse and the
  keyboard (Tab into the field, Enter to submit).
- **Pass:** the same results and layouts as on the phone, the drawer expands within the window, the
  deep link selects the chat in the list pane and shows the message in the detail pane, and Enter
  records the recent search without closing search prematurely.
- **Source:** ADR-218 host wiring (`DesktopShell.kt`).
- **Status:** TODO

### SEARCH-12 — Long history, accessibility and appearance

- **Setup:** a history with ≥ 5,000 messages and ≥ 200 attachments on a mid-range phone.
- **Steps:** search a very common word; measure the pause before results appear (stopwatch, three
  runs); run with TalkBack on; test dark mode and 200 % font scale.
- **Pass:** results appear within ~1 s per run (record the numbers), TalkBack announces the counter
  and each row ("Budget_Q4.pdf, file, Design Team, 10:12"), no chip or row clips at 200 % font, and
  the chip/section/row colours use the theme tokens in both light and dark (no hard-coded colours).
- **Source:** ADR-218, performance and accessibility sections of `docs/ui/search-ui.md`.
- **Status:** TODO

## 4.W4. Wave 4 desktop/kernel functional checks (reviewed 2026-11-01)

Automated repaired suites pass, but every check below is still **TODO**. Record date, commit, OS/API/provider,
hardware/settings and actual evidence; use isolated non-sensitive developer data. No phone/radio/call session without
owner authorization. Measurements follow functionality, in section 5/Wave 4 profiling; no absolute FPS/power promise.

### PERF-E03 — Hidden-window GHOST, workload START/FINISH and liveness (OPT-O19-07)
- **Setup:** desktop plus paired peer on real LAN, discovery packet/log capture; STANDARD/BOOST/ECO/GHOST, real
  transfers/calls/PTT available. Authorized session only.
- **Steps:** hide idle STANDARD then restore; while already hidden start/finish transfer, verification, call and PTT
  separately. Select GHOST hidden; hide/restore already GHOST. With hub relay connected, observe REST presence as
  another hub peer comes/goes. CPU/power comparison is optional measurement after these behavior checks.
- **Pass:** idle non-GHOST effectively downscales ECO; workload START restores/preserves selected mode and FINISH
  reevaluates. GHOST stays GHOST with no new advertising. Restore returns selected mode; transfers/calls/PTT remain
  live; hub presence poll stays ungated. Record packets/sessions separately: connectionPolicy reads selected mode and
  not every ECO knob has a desktop consumer. Effective-mode change alone is not a power/packet result.
- **Source:** ADR-305/298, ERROR-943, EXP-117; DesktopDiscoveryDownscaleTest, activity-helper truth table.
- **Status:** TODO (automated transitions pass; physical packet/PTT/liveness not run).

### PERF-E06 — Actual AWT drop uses current repository/destination
- **Setup:** real desktop window, two paired peers and a group, small non-sensitive files, pre-ready interval and
  send/message logs. Isolated data; never clear the owner's install.
- **Steps:** navigate A/B/group/non-chat tabs, drop into current conversation, repeat just after readiness and after
  minimize/restore; try pre-ready/non-chat drop.
- **Pass:** allowed drop inserts/sends to current peer/group, never pre-boot EmptyFlashChatRepository or prior closure.
  Pre-ready/non-chat drop cannot silently send to obsolete target; DropTargets do not accumulate.
- **Source:** ADR-300, ERROR-941 (superseded), ERROR-948; DesktopCompositionOwnershipTest.
- **Status:** TODO (structural regression/compilation pass; actual AWT event not run).

### PERF-E07 — Stored-ON radio survives tab/window/tray lifetime
- **Setup:** supported desktop/radio hardware in explicitly authorized session; stored master ON in isolated settings,
  manager/link logs; radio driver unchanged.
- **Steps:** launch without visiting Settings; observe initialization. Switch tabs, open/close Settings,
  minimize/tray/restore; deliberately toggle OFF/ON and exit.
- **Pass:** stored ON starts from application root without Settings; tab/window lifetime never creates/disables/disposes
  controller. OFF releases, ON publishes one manager; existing radio messaging/voice preserved.
- **Source:** ADR-303, ERROR-944; composition ownership and radio controller tests.
- **Status:** TODO (host checks pass; hardware not run).

### PERF-E08 — Live Windows reduced motion reaches window/toast
- **Setup:** real Windows, Flash reduced motion OFF, visible main window/toast; manually use system Animation effects.
- **Steps:** toggle OS animation OFF/ON without resize/tab change, repeat hidden/restore; enable Flash reduced motion
  and repeat. Separately use failed-query fixture; record five-second poll/update latency.
- **Pass:** successful BOOL zero disables motion; main window/toast observe preference during polling/update cycle
  without unrelated event. Flash setting wins by OR; later unknown retains learned state, initial unknown falls back.
  No Linux/macOS OS detection inferred.
- **Source:** ADR-308, ERROR-947; DesktopOsReduceMotionTest; official SystemParametersInfoW checked 2026-11-01,
  URL in docs/ui/accessibility.md.
- **Status:** TODO (mapping/Flow/read-only Windows API query pass; visual toggle not run).

### PERF-K05 — Physical Android JCA parity and failure recovery
- **Setup:** authorized physical supported Android API/provider session, test-only vectors, repaired JVM outputs,
  all security suites retained. Record provider/algorithm; never export keys or copy keystore.properties/.jks.
- **Steps:** AES-256-GCM vectors, bad tag/AAD, changed-key recovery, identical immutable hub-chunk reseal, HMAC key
  changes, ECDSA/ECDH and mutated-SPKI rejection; repeat concurrently. Compare one-shot/independent streaming SHA.
  Inspect operation lifetime separately: correctness tests do not prove zeroization.
- **Pass:** vectors/failures match reference; failure cannot contaminate later operations; invalid SPKI cannot retrieve
  cached valid key; immutable-chunk reseal deterministic. No keyed Cipher/Mac ThreadLocal/global cache, no
  algorithm/key-size/nonce/AAD/pin/wire downgrade, no security suite excluded from every gate. Report provider-specific
  outcomes honestly; no erasure/zeroization conclusion from output alone.
- **Source:** ADR-312/314/350, ERROR-952 (superseded), ERROR-953/954; official Android/JDK Cipher/Mac references.
- **Status:** TODO (JVM/Android-host parity/concurrency pass; physical providers not run).

## 5. Measurements — do these last

They replace every *(measure)* estimate in the plans and decide tuning. Record each in `logs/experiments.md`.

| ID | What | Procedure | Decides | Status |
|---|---|---|---|---|
| MEAS-01 | **PC0** baseline: screen-off battery/hour with 0/1/4/8 idle sessions and 19 peers (held since ADR-057 raised the ceiling to 24; before it: 8 held + 11 refused); reconnect after a Wi-Fi toggle | [`docs/network/PC0-RUNBOOK.md`](../network/PC0-RUNBOOK.md) (peer farm + `tools/pc0/phone-baseline.ps1`) | How aggressive ECO must be | TODO |
| MEAS-02 | **PC6** scale: 20 peers per mode (battery, reconnect storm, delivery latency to a screen-off ECO phone) | Same rig as PC0 | ECO's ~1 min bound; whether groups go to 32; then **PC7** tuning and the default mode | **POSTPONED** (owner 2026-09-29, ADR-056, [FO-05](../FUTURE-OPTIMIZATION.md)). Not deleted, not blocking. Group size stays capped at 20 until it is done. |
| MEAS-03 | **G0** calls: 3-way video CPU, temperature and dropped frames; decoder instances; voice with 4/8/12 connections; 2.4 vs 5 GHz throughput | GROUP-VIDEO-PLAN §6 G0 | The §4.2 budget tables | TODO |
| MEAS-04 | **G0 codecs** C1 (desktop VP9 on webrtc-java 0.19.0), C2 (`MediaCodecList` on the BelFone and a mid-range phone), C3 (VP8 software vs H.264/VP9 hardware, 540p, 10 min) | GROUP-VIDEO-PLAN §4.6 | Whether **G4b** is built | TODO |
| MEAS-05 | CPU warning threshold (40 % of all cores for 30 s) against real calls | `CALL_DIAG proc cpu=` from GRP-08 and CALL-03 | The G6 threshold | TODO |
| MEAS-06 | Desktop render cost: capture + BGRA conversion + Skia upload was ~1.5 of ~2.5 cores (EXP-017) | Profile a 4-person desktop call | Whether hardware video (ADR-052) or render work comes first | TODO |
| MEAS-07 | **DR0** discovery failure matrix: for each of home router, mesh in bridge mode, router with IGMP snooping, client isolation, Android hotspot with 2+ clients, desktop with Hyper-V/VPN adapters: does mDNS work, does the `224.0.0.168` beacon work, does a directed broadcast arrive, is TCP 45822 reachable; screen on and off | Plan §4 DR0 (a small broadcast test sender is enough); log in `logs/experiments.md` | Which network each of DR2 (broadcast) and DR3 (subnet sweep) fixes. DR2/DR3 are built without waiting for it (owner 2026-09-29); DR6 (BLE) is postponed, FO-02 | TODO |
| MEAS-08 | **Signed groups (ADR-044 V1):** identity-key sign latency (StrongBox and TEE phones, desktop) and ECDSA P-256 verify cost per message and per bundle, including a 100-message catch-up round in a 6-member group and a first bundle of a 20-member v2 group (up to 21 verifications; ADR-044 V2) | Add a temporary `PERFORMANCE` timing log around `GroupSigning.signMessage` and `SignedGroups.verifiedAuthorLabel`, run GT-02 step 3 and a 100-message sync; log in `logs/experiments.md` | Whether the per-peer verification budget (120 per minute) and the message path need tuning, and whether signing on the send path needs to move off the caller | TODO |
| MEAS-09 | **Group video floor** (ADR-066): the encoder floor is now at most half the copy ceiling and dropped on every voice-priority rung (HIGH 360p copy: 225 kbps instead of a pinned 450); is half the right ratio, and does a 720p copy want 600 kbps? | 3 devices on a hotspot, record `video sender tuned` lines plus received fps / freeze count at 360p, 540p, 720p copies with the floor at 0, 1/4, 1/2 and 1 of the ceiling | The floor ratio in `groupVideoTuning`; whether the profile floor stays | TODO |

---

### UIPERF-01 — Chat search, history, and tab timing

- **Setup:** Same seeded conversation and folder/archive fixtures on Android and Desktop. Compare the same profileable APK variant on physical Android devices at 60, 90, and 120 Hz where supported.
- **Steps:** Switch folders, type and clear searches, toggle Search all folders, run an archive search, and open a body-only or attachment hit. Fling a history with standalone messages and albums, load an older page, and return to Chats. Run the two new frame benchmarks against the baseline and changed revisions.
- **Pass:** Results stay within the selected scope, hits open the expected messages, and the prepend preserves the visible anchor. Record P95/P99 frame CPU and deadline overrun and janky frame rate. The changed build shows no repeatable regression across matching samples.
- **Source:** [Compose performance pass](../ui/performance.md#compose-performance-pass--2026-12-05).
- **Status:** TODO. V760 Android 13 verified basic chat search and all four regular tabs. The profileable build passed 12 checked tab selections with a `gfxinfo` frame sample (`EXP-147`). Seeded search, history, and matched Perfetto frame comparisons are still due.

### UIPERF-02 — Hub refresh, Nearby resize, and Transfers progress

- **Setup:** Hub-enrolled Android and Desktop hosts, discovered and paired peers, and transfers in offered, active and completed states.
- **Steps:** Refresh Hub in both layout directions, mark a story read, repeat with reduced motion, resize Nearby across each supported column breakpoint, and let multiple transfers progress into History.
- **Pass:** The Hub light stays on the wire and moves toward the device node with normal motion. Reduced motion shows a stationary wire. Nearby recomputes columns at the same breakpoints and keeps the peer actions available. Transfers retain section order and progress updates. In a Compose trace, the Hub light phase does not recompose `FlashHubLine` each frame.
- **Source:** [Compose performance pass](../ui/performance.md#compose-performance-pass--2026-12-05).
- **Status:** TODO.

### UIPERF-03 — Android time to full display

- **Setup:** Physical Android device with the profileable benchmark build, with one cold-start series per launch animation setting.
- **Steps:** Run `StartupBenchmark#startupColdNoCompilation` and inspect JSON and traces. Run `P0-PROF-01` for the separate compilation-profile comparison once the captured profiles are packaged.
- **Pass:** Successful starts emit both `timeToInitialDisplayMs` and `timeToFullDisplayMs`. The fully drawn signal follows engine readiness and a settled launch gate. Tab gestures begin after the launch overlay exits. Record both medians with the animation setting.
- **Source:** [Compose performance pass](../ui/performance.md#compose-performance-pass--2026-12-05).
- **Status:** TODO. On V760 Android 13 the profileable build reported both metrics in a successful five-iteration cold series (`EXP-147`). A matched series changing the launch animation setting and a matched pre-change run are still due.

## Results log

Newest first. One entry per test session: date, build, devices, tests run, result, and links (ERROR/EXP).

### 2026-12-10 — Master test deployment: join from the app on two phones

- **Build and devices.** Debug arm64 build of `feature/master-server` at `634ef279` with the test master's address and listing key built in (`-PflashMasterUrl`, `-PflashMasterListingSpki`). Infinix (Android 14) and V760 (Android 13). Test master on `myserver`.
- **Verified.** OJR-09 PASS on both phones: each found the owner's organisation "Soko aerial" in the list, asked to join, was accepted in its console and enrolled about a second later (probe lines above). Owner reported chat and invite working between them.
- **Owed.** MTEN-10's call and second-organisation halves; the new TENUX-01..04 and MMON-01..03 checks for the console work built the same day.

### 2026-12-05 — Group and offline sync host review

- **Build:** `bb12b9b5` on Windows, Android debug APK assembled. Existing gate reported 5,033 passed, three skipped, zero failures across 582 suites.
- **Scope:** LAN history requests and catch-up, offline mutations, Hub signed roster projection and mailbox replay, and Android/Windows conversation states. Seven temporary host probes reproduced the offline cursor, lost marker, delete, delayed choice, unrelated-peer request, stale removal and cold rename behaviors. Live device and deployed Hub cases remain TODO.
- **Source:** [Group and offline sync review](../audit/2026-12-05-group-and-offline-sync-review.md), ERROR-1122–1129 and the existing ERROR-1103. See GSO-01–09 for installed-app acceptance.

### 2026-12-05 — Ordinary-use module bounty host pass

- **Build:** `bb12b9b5`, Windows host. Android debug APK and both benchmark variants compiled. Android lint reported zero errors, 190 warnings and one hint. No installed-app or device acceptance cases ran.
- **Result:** 7,523 Gradle tests passed, 11 skipped and 15 failed across 887 suites. All failures stopped in the vendored JVM WebRTC audio fixture. Admin Console Node tests passed 97/97. The desktop SDK sample hit the existing strict checksum failure on the scratch publication and compiled on an offline diagnostic retry with lenient verification.
- **Source:** [Per-module evidence](../audit/2026-12-05-module-bug-bounty.md), ERROR-1116–1121 and the existing ERROR-834 and ERROR-1040. UXB-01–09 remain TODO.

### 2026-12-05 — FLOG-01–07 host follow-up

- **Build:** `bb12b9b5`, Windows host, Android debug assembly passed. The owner chose host-only verification. No physical acceptance status changed.
- **Result:** 328 tests passed across 21 suites in transfer, network, discovery, swarm, enterprise, common, app, messaging and server. The unchanged Android thermal governor replayed `SEVERE → NONE → SEVERE` 466 ms after a recovery with simulated Android callbacks and a steady 45.1 °C battery. The actual transfer repository attempted a channel open with a confirmed checkpoint when the identity provider was absent or returned null. A provider returning changed metadata triggered refusal before any channel opened. App source checks confirmed the Android wiring and export boundary.
- **Source:** [Field log audit and individual host results](../audit/2026-12-05-android-full-log-review.md#host-follow-up--2026-12-05), ERROR-1109–1115. FLOG-01–07 physical checks remain TODO.

### 2026-11-23 — Swarm Retry APK installed on the V760

- **Build and device.** Release-signed arm64 Flash 2.3.2 with `d2a5936b`. V760 on Android 13.
- **Verified.** In-place install, retained original install date, matching installed APK checksum, cold launch and more than 2 minutes and 45 seconds with the same process and foreground service. Zero new Flash crashes.
- **Owed.** The actual failed-row Retry and published file check in SWM-RETRY-01. The current Windows refresh is ready for WIN-UPGRADE-02.

### 2026-11-23 — Refreshed group voice APK installed on the V760

- **Build and device.** The release-signed arm64 2.3.2 build from `2457c0fa`, including group sender fix `54a69dcb`. V760 on Android 13.
- **Verified.** In-place install, original install date, installed APK checksum, cold launch and more than 2 minutes and 45 seconds in the same process with the foreground service active and zero new Flash crashes.
- **Owed.** Play a newly sent note on both recipients with the rebuilt senders under GROUP-VOICE-01.

### 2026-11-23 — Signed Flash 2.3.2 in-place update on V760

- **Build and device.** `fa1a4118` on `dev`. V760 on Android 13, release-signed arm64 APK. Original install Flash 2.2.0 (5), release Flash 2.3.2 (7).
- **Verified.** Package upgrade, cold launch, original install date and installed SHA-256. The process remained alive and the foreground service stayed active for 2 minutes and 55 seconds with no new crashes. [ERROR-1048](../../logs/errors.md#error-1048--signed-android-release-crashes-during-startup-verification-on-android-13) · [ERROR-1049](../../logs/errors.md#error-1049--signed-android-update-can-leave-a-foreground-service-start-pending)
- **Owed.** Live Hub policy and reconnect on signed Android, Quick Settings and foreground restart on API 34+, and the installed Windows steps in IFREV-02.

### 2026-11-23 — Hub policy startup smoke on Android debug

- **Build and device.** `692ebe5f` on `dev`. Flash 2.3.2 debug (version code 7), arm64, Infinix X6882B on Android 14.
- **Verified.** In-place update, cold launch, existing Hub enrollment, successful directory sync and over 90 seconds in the original foreground process with no new Flash crash. [ERROR-1047](../../logs/errors.md#error-1047--android-crashes-when-reading-hub-group-policy)
- **Owed.** IFREV-02 still needs rebuilt signed Android and installed Windows startup and the live policy changes and reconnect sequence.

### 2026-11-18 — Test Hub rollout and Android installation

- **Build and device.** `d3c50b78` on `dev`. Infinix X6882B on Android 14 with Flash 2.2.0 debug, build code 5. The matching Hub distribution runs on `myserver`.
- **Verified.** In-place update and matching APK digest. Android verified the test hostname and resolved both HTTPS invite routes and `flash://g/2` to Flash. The Hub kept its server identity and passed health, invite landing and access checks. The deployed build matches the local Hub artifact.
- **Owed.** INVITE-LINK-01 and IFREV-06 still require a real invite to reach confirmation from the browser or camera. IFREV-01..05, HUBWORK-06/07, UXPOL-16/17, MEDIA-PLAY-01..04 and DESK-RESUME-01 still need their functional device steps. See the [rollout entry](../../logs/progress.md#2026-11-18--android-test-install-and-matching-hub-rollout).

### 2026-11-08 — Release 2.2.0 signed-device pass, blockers and a functional batch (Infinix + Samsung)

- **Requested:** FLASH-REL22-DEVICE; run the signed 2.2.0 release checks first, then up to eight useful
  backlog cases on the two USB phones. Owner asleep; agent-operated.
- **Build / tree:** working tree `64092bf3` (release branch, product code `1b71d4e0`); installed for the
  functional batch: **2.2.0 debug** from `app/build/outputs/apk/debug/app-universal-debug.apk`
  (2026-11-07 17:03, versionName 2.2.0 / versionCode 5). Release artifact:
  `dist/2.2.0/Flash-2.2.0.apk` (SHA-256 `e53c4770…a55461`, release cert `b695f4d6…e89af`).
- **Devices:** Infinix X6882B `<Infinix serial>` (Android 14, API 34, 1080×2460 @480 dpi = 360×820 dp);
  Samsung SM-G986U1 `<Samsung serial>` (Android 13, API 33, 1440×3200 @450 dpi with a 720×1600 @300 dpi
  override = 384×853 dp). Both on `test LAN` (5 GHz).
- **Baseline:** both phones had a **debug-signed** 2.1.0 (versionCode 4, cert SHA-256
  `703647c1…d7762`), Infinix first installed 2026-10-22, Samsung 2026-09-02. Existing chats and pairings
  were intact (Infinix: Flash Hedgehog, Flash Olive, Flash Gecko, Flash Fox, Flash Gazelle, Flash Walrus,
  1 archived; Samsung: group "test 1", paired Flash Raspberry).
- **Release result: BLOCKED on the signed artifact.** `adb install -r dist/2.2.0/Flash-2.2.0.apk` failed on
  both phones with `INSTALL_FAILED_UPDATE_INCOMPATIBLE: Existing package com.transfer.flash signatures do
  not match newer version; ignoring!`. Uninstall/clear was forbidden, so REL-02/03/07 and the signed-build
  halves of REL-06/MIG-01 remain owed. A data-preserving debug 2.2.0 install was then used for functional
  checks: `adb install -r` Success on both, 2.1.0 → 2.2.0, firstInstallTime unchanged, all chats/pairings
  still present, no Room/migration error or FATAL exception.
- **Tests run (results):**
  - `REL-01` **PASS** — artifact checksum, v2+v3 signatures, release cert, versionName 2.2.0 / code 5.
  - `REL-02` **BLOCKED**, `REL-03` **BLOCKED**, `REL-07` **BLOCKED** — signature conflict / no clean install.
  - `REL-04` **PARTIAL** — the signature-conflict half reproduced; v2.0.0-beta and clean reinstall not run.
  - `REL-06` **PARTIAL** — on the non-enrolled Samsung: Radio gateway page is labelled Beta, shows "No
    radio set up yet / Radio gateway is off." and no fake controller; Profile A dimmed Not supported with
    its sentence; Enterprise offers enrolment only; no crash.
  - `MIG-01` **PARTIAL** — release-key path blocked; the debug 2.1.0→2.2.0 in-place upgrade kept chats,
    pairings and history, with `firstInstallTime` unchanged and no migration error.
  - `SECAUD-22` **FAIL (ERROR-1010)** — the pairing initiator's consent card does not appear while the
    Nearby tab is open (3 attempts); it appears only after switching to Chats. Both cards then show the
    same code (e.g. 392 367), both accepts are required, and both devices reach Paired/trusted. The
    initiator UI step fails as written. Windows half not run.
  - `W1-NACK-01` **FAIL (ERROR-1011)** — A revoked B offline; B queued `queued-nack`, reconnected, and A
    logged nine no-stored-session-key drops over 3 minutes. B received no `PAIR_REVOKE`, stayed Connected
    and kept the message Sent until B was locally revoked at 04:11:57. The Android legacy inbound handler
    (`DiscoveryEngineHolder.kt:2643-2645`) logs and returns without the negative-ack callback.
  - `W1-REVOKE-03` **FAIL (ERROR-1011)** — A's prefs got `revoked_9a644186…` and lost the pin/pairing;
    B kept `paired_adb2d87d…` + `pin_adb2d87d…` and had no tombstone. Manual Pair after revoke was not
    retried, so the manual-repair half is unproven too.
  - `W1-TITLE-01` **PARTIAL (ERROR-1011)** — B's title stayed "Flash Hippo" (never the raw UUID), but its
    header stayed Connected instead of Not paired.
  - `TABREF-01` **PARTIAL (ERROR-1012)** — direct 1:1 accept, moving %/speed/ETA, pause from sender,
    receiver "paused by sender", resume, completed 512 MB transfer, Retry on the empty-file failure, files
    opened from the bubble. Group/queued/cancelled/bulk/clear and Windows not run. Waiting-for-acceptance
    wrongly read "Paused (Tap to resume)"; two delivered files flipped to Failed after the revoke.
  - `TABREF-02` **PARTIAL** — identity, discovered/paired rows, Pair/Chat/three-dot, Scanning/scan done,
    responder consent card; Connect by IP, quiet 30 s, pause discovery, network off and Windows not run.
  - `TABREF-03` **PARTIAL** — current phone widths only; 48 dp interactive nodes measured, wrapping and
    reachability seen; 320/1440 dp, 200% font, TalkBack, keyboard, reduced motion and Windows not run.
  - `RECEIVE-CAT-01` **PARTIAL** — direct path only; 1 MB and 512 MB `.bin` files landed in
    `FlashReceived/Other` and matched the sender SHA-256 (`07023baa…`, `579e9e4b…`); other categories,
    duplicates, custom folder, Hub/swarm and old-build resume not run.
  - `TABREF-04` **BLOCKED** (no Windows laptop); `RECEIVE-CAT-02`, `REL22-01..05` **BLOCKED/NOT RUN**
    for the missing backup/audio/Hub/JitPack prerequisites.
- **Transfer/chat smoke on 2.2.0 debug (not the signed release):** two-way text delivered both ways; a
  1 MB and a 512 MB file transferred, the 512 MB paused at 57% and resumed, both SHA-256 hashes matched
  on the Samsung; test files were deleted after verification.
- **Cleanup:** the test pairing was revoked on both phones (no trust between them and the earlier
  Raspberry/Fox/Hedgehog pairings untouched); the two test files were deleted. Test-created tombstones
  `revoked_<peer>` remain on both phones and are cleared by a future manual Pair (ADR-353).
- **Evidence:** `%LOCALAPPDATA%\FlashTestEvidence\20261108T033000Z\report.md`
  (screenshots, `apksigner` output, install logs, full logcat, `key-log-excerpts.txt`). Errors
  ERROR-1010/1011/1012. No commit, push, tag, release or deployment was made.

### 2026-11-08 — Retest owed after release defect fixes

The fixes are in the `codex/release-2.2.0` working tree. The earlier device results above are
unchanged; OpenCode's follow-up `adb devices -l` found no phones. Use the new debug APK for the
following data-preserving retests when the two debug-signed phones return:

- **SECAUD-22:** Pair from Nearby without changing tabs. Verify one approval card per device,
  matching codes, no pairing after one approval, successful pairing after the second, and no trust
  change on decline. The Windows leg remains separate.
- **W1-NACK-01 / W1-REVOKE-03 / W1-TITLE-01:** Revoke the test pair while the peer is offline.
  On reconnect verify it receives the revoke, its queued text fails, the chat shows Not paired with
  its friendly name, the tombstone survives reconnect, and manual Pair works again.
- **TABREF-01:** Offer a file without accepting it. Verify the sender shows waiting, with no Resume;
  accept on the receiver, finish and hash the file, then revoke the test pair. The completed file
  must stay completed and its chat bubble must never show Failed or Retry due to the revoke.

#### Retest result (2026-11-08, second run — phones returned)

Same two debug-signed phones, `adb install -r` of the fixed universal debug APK
(`77b1e108…123d8`), data preserved. Infinix X6882B (Android 14, A) + Samsung SM-G986U1
(Android 13, B), `test LAN`.

- **SECAUD-22 — Android half PASS; Windows half not run → case PARTIAL.** Pairing from Nearby
  showed one consent card per device (initiator card included) with matching codes; decline changed
  no trust; one accept alone paired nothing; both accepts paired and wrote `paired_`+`pin_` on both
  sides. Matching codes observed: `464 780` (Infinix initiated, paired) and `573 299` (Samsung
  initiated at 12:46, did not complete); the 12:49 Samsung-initiated retry paired but its card code
  was not captured before the accepts.
  Two Samsung-initiated attempts had failed earlier with `Pairing stopped: the security check
  failed…` and one attempt showed no initiator card for the whole window — intermittent, tracked as
  **ERROR-1013** and in **ERROR-1010**. Windows leg owed (isolated desktop handoff reached its
  auto-close deadline after a matching `949 262` card).
- **W1-NACK-01 — PASS.** A revoked B while B was offline; B reconnected and logged
  `Flash Hippo no longer trusts you. Pair again to reconnect.` (12:37:04.087); its queued
  `retest-nack` became **Failed** at 12:37:04.102 with
  `Failed 1 queued message(s) to adb2d87d…: The other device no longer trusts you. …`. A logged
  `Received FLASH_SEC frame from 9a644186… with no stored session key; dropping` (12:37:03.514)
  and resent the revoke; B's header read **Not paired**.
- **W1-REVOKE-03 — PASS.** After the revoke B's prefs held `revoked_adb2d87d…` and no
  `pin_`/`paired_` for A; B's auto-connect did not re-pin; A stayed in Nearby with **Pair**. A
  manual Pair at 12:49 cleared `revoked_`, saved the pin and delivered a new text both ways.
- **W1-TITLE-01 — PASS.** After the revoke B kept **Flash Hippo** (never the raw UUID) and the
  header read **Not paired**; both survived a force-stop/relaunch at 12:37:45.
- **TABREF-01 — retested slice PASS, case stays PARTIAL.** The 8 MiB offer showed
  `… Waiting for the other device to accept` / `Awaiting acceptance` with only **Cancel transfer**
  (no Pause/Resume); the receiver accepted ~46 s later, the transfer completed with
  `chunkVerified=true wholeFile=MATCH`, SHA-256 `918c4b1f…12ac7` on both, and the completed file
  stayed **Sent**/completed after the revoke. Group/bulk/cancel halves and Windows remain
  unexercised.
- **Desktop smoke (separate worker, merged from `desktop-ready.md`) — PASS for launch, isolation,
  discovery, resize/density and the reachable controls; TABREF-04 PARTIAL (not claimed).**
  Findings from the running build: the Transfers **empty** state has no page heading (per
  `FlashTransfersScreen.kt` the header exists only in the populated list, so a fresh profile cannot
  show it), Esc does not dismiss the Connect by IP dialog, and Settings → About shows
  `Version 1.0.0-desktop` while the artifacts are 2.2.0-beta.1 (`DesktopEngine.appVersionName` is
  hardcoded). No crash; one mDNS warning and one `session.down … Connection_reset` from the
  auto-connect probe. Windows SECAUD-22/interop remain owed.

Evidence: `%LOCALAPPDATA%\FlashTestEvidence\retest-20261108T121940Z\`
(`phone-report.md`, `phone-infinix.log`, `phone-samsung.log`, `sec22c-1-*`, `sec22e-1-*`,
`repair-chat2-*`, `desk-pair-infinix-card.png`). Synthetic files were deleted after hashing; the
test pair was left in place after the verified re-pair.

#### Release-closeout retest after the pairing fix (2026-11-08, 13:31–14:05)

The instrumented debug build (`2dfdf77d…`) reproduced the intermittent initiator failure as an
**identity mismatch, not a timing race**: after an offline revoke the pin store refuses the automatic
pin write (ADR-353), so the first outbound pairing had neither a stored nor an observed key and
`PairingV2.matchesPinnedIdentity(claimed, null)` failed before any code appeared
(`13:31:24.264 pairing.pin none`, `13:31:24.266 event.failed reason=identity-mismatch`). Fix:
`TofuPinVerifier` now always reports the key a first-use connection presented to the pairing
observed-key map in both dial directions; no pin is written for a revoked peer and the tombstone,
numeric comparison, both accepts and TLS fail-closed check are unchanged. `PairingUiMapper` also
stops rendering the code-less `AwaitingPeerNonce` phase as "waiting for peer to confirm".
Focused regressions: `FlashPinVerifierTest.tofuPinVerifierObservesFirstConnectKeyWhenThePinWriteIsRefused`
and the mapper phase assertions. Device result: **8/8 pairing cycles PASS** (both initiator
directions × initiator-first/responder-first accept orders × 2), each with matching cards, both
accepts, `paired_` on both phones and a delivered text; the critical manual re-pair after the
offline revoke succeeded (cards `538 889`, texts `postrevive-b2a`/`postrevive-a2b`). W1-NACK-01,
W1-REVOKE-03, W1-TITLE-01 and the TABREF-01 affected slice were re-verified on the same build
(8 MiB transfer `555b7383…` matched; completed file stayed completed after the revoke; waiting row
showed only **Cancel transfer**). Three cards were dismissed by `declineLocal` with no ADB input
(scrim/back dismissal is intentional per UI-032); no protocol reset or trust change occurred.
Evidence: `release-final-20261108T131525Z\android-code.md` and the `pair-*.log`/`cycle*-*` captures.

The signed APK in `dist/2.2.0` predates these fixes. Rebuild it before signed acceptance. The
release-key upgrade still requires a compatible release-signed 2.1.0 install with existing data.

### 2026-11-05 - Chat redesign port, first device pass (Infinix X6882B)

Build: branch `design/chat-redesign`, arm64 debug APK from the port + fixes (`7442ef16`, `b1a8c2da`, `4e71680a`,
plus the device-pass fixes in the next commit). Device: Infinix X6882B, Android 14, 1080x2460 @480dpi.

Ran: CHATUI-13 PASS, CHATUI-14 PASS, CHATUI-15 PARTIAL, CHATUI-16 not run as a full walk. Wallpaper presets and the
six named colours, Undo, persistence across force-stop, dark mode, the composer's mic-to-send crossfade with the IME
open, the compact header lock and the profile sheet were exercised by hand.

Found and fixed: **ERROR-990** (the wallpaper modifier dropped its receiver chain, so every preset swatch measured
0dp and the preview lost its height/clip), the header encryption chip clipping to "En" (now the compact lock), a
14-character header title truncating (17sp title + tighter paddings; 13 fits), and a PowerShell round trip that
corrupted the `Applied ...` line (the ERROR-989 class; repaired, codepoint-checked).

Still owed: the group info/settings re-layout, inline bubble time, a file bubble on the wallpaper, the full icon walk,
the desktop half of every item above, and the wave of existing `CHATUI-01..12` mock checks.



### 2026-11-05 - Two-phone device backlog session (Infinix + Samsung)
- **Code / build:** `dev` `b07cc61f`; debug APK installed with `adb install -r` on both phones (data preserved; first-install dates unchanged: Infinix 2026-10-22, Samsung 2026-09-02).
- **Devices:** Infinix X6882B (Android 14) `13114704AP002141`; Samsung SM-G986U1 (Android 13) `R5CN21CNJAF`; same Wi-Fi LAN (`Ayaata Wifi_5G`, 192.168.0.199 / .107).
- **Tests run:**
  - `FGS-01`: PASS on the Infinix cold start: app/service started, `dumpsys activity services` shows `isForeground=true foregroundId=41`, no `ForegroundServiceDidNotStartInTimeException`.
  - `XFER-RETRY-01`: PASS for the empty-file case. An empty `Download/empty-flash-test.txt` produced the visible Failed row `This file is empty (0 bytes), so there is nothing to send. (Tap to retry)`; tapping Retry twice, and again after force-stop/relaunch, left the row Failed and the process alive (`pidof` stable, no `totalBytes`/FATAL exception). The unreadable-source variant was not separately created.
  - `RADIO-PROFILE-A-01`: PASS for the UI/selection check: Radio → Settings shows Profile M selected, Profile A dimmed with **Not supported** and the red sentence "Profile A cannot carry Flash chat. Select Profile M; your radio stays connected."; tapping Profile A does not select it. The transmit step was not run because the radio link was `Link lost`.
  - `RADIO-PATH-01`: core case already PASS (owner report above). Link-down/Never-banner steps were not fully run; with the peer reachable through the hub the composer banner correctly did not claim the peer was offline. The phones were left with the Infinix chat restored to **Automatic**.
- **Blocked:** `RADMOVE-01..03`, `RADCONL-01..05`, `RADCHAT-DEV02..07`, `RADCHAT-POLICY-01`, `RADCHAT-STOP-01`, `RADUI-DEV04` need the physical radio powered/paired; the Infinix remembered VR-N76 shows `Link lost` and the radio path logs `Bluetooth_is_off`/no link. No radio test was marked pass by inference.
- **Notes:** This was an automated/ADB-assisted UI run, not a human visual/audio pass. No app data was cleared or uninstalled.

### 2026-11-05 - Radio path switching works on hardware (owner report)
- **Code / commits:** `dev` `2b22ca9e` (radio gate merge `bfe2c943`; Profile-A UI `b17152a2`; composer policy notice `16b36570`); the phone build that produced `flash-log-1793885189795.txt` carried the `policy`/`pairKey` probes.
- **Devices:** Infinix X6882B (Android 14) + Windows desktop, both radio gateways connected over their VR-N76/COM serial links, Profile M.
- **Tests run:** Owner set the phone chat's **Radio fallback** to **Automatic**; bidirectional short texts work. The earlier one-way failure was the phone's `policy=NEVER`; turning both radios off/on restored receive, and `RADIO-PATH-01`'s core Android→desktop case then passed. The phone log had shown `radio.path … policy=NEVER pairKey=true gateway=true connected=true`.
- **Result:** **PASS for the core radio path** (bidirectional text). The `Never` composer banner, the link-down/LAN-dial step and `RADIO-PROFILE-A-01` were not separately reported and stay TODO in their test entries. `ERROR-985` is device-confirmed; `ERROR-988` is resolved by the radio power-cycle plus the policy change (RX had no app-side ACK defect).
- **Notes:** Profile A remains unsupported and is now visibly unavailable. The second RFCOMM open / session-redial shape in the log is still a separate open reliability item (P2-4), not required for this pass.

### 2026-11-05 - Hub console redesign approved and ported
- **Code / commits:** `agent/console-redesign` / `d3fb6c33` (design) and the port commit on the same branch; base `dev` `a7ff5636`.
- **Environment:** Windows, Chrome 1440/768/390 against the design build and a mock-API review of the shipped console; no physical device needed for the admin console.
- **Tests run:** `design/server-console` review build (final screenshots); console Node tests 83/83; `AdminConsoleWebTest` 15/15; `AdminConsoleApiTest` 10/10; every route rendered without console errors/overflow in the review harness; sign-in and sign-out exercised.
- **Result:** owner approved the direction; the shipped console now uses the approved shell, Overview, auth frame and visual system. The design record and prototype remain in `design/server-console/`. `CONSOLE-D02..D07` remain for owner/browser verification; `CONSOLE-D07` code side passed and its owner confirmation is owed.
- **Notes:** no fictional "Meridian Works"/"Production" in the shipped build; the hub name comes from `/overview`. The relay strip is sampled by the open console because the hub keeps no history by design.

### 2026-11-01 - Wave 4 repaired host verification (not a device/performance result)
- **Code / commits:** E delivered 00a7a51f plus reviewed repairs committed as b2b61b92; K delivered 6d9c9227 plus
  reviewed repairs committed as 22a53994; both base baf77753. These targeted runs preceded the repair commits;
  E had no later source change, K only a later KDoc clarification. Expanded merged-tree gates not yet run at this entry.
- **Environment:** Windows/JBR 21, machine lock. No physical Android/radio/call session or real app launch.
- **Automated results:** E forced desktop JVM/compile **259 tests**, zero failures/errors/skips; 66/66 tasks,
  BUILD SUCCESSFUL in 6m 51s. K forced common/security JVM + Android-host **602 tests**, zero failures/errors,
  two documented POSIX-only Windows skips; 32/32 tasks, BUILD SUCCESSFUL in 3m 50s. Commands in logs/progress.md.
- **Scope:** GHOST/hidden edges, boot/structural ownership, logger latch/shutdown and motion mapping/Flow/native read;
  mutable-SPKI/header/flush regressions, Unicode/locale/concurrency and crypto parity/key-change/failure/reseal.
  A read-only Windows query is not a live visual toggle check; Android-host is not physical Android provider behavior.
- **Backlog outcome:** **PERF-E01..E08 and PERF-K01..K05 remain TODO.** Automated prerequisites passed, not the whole
  manual test. EXP-115..124 numeric claims remain WITHDRAWN/NOT MEASURED. ERROR-943..948/953..956 statuses are in
  logs/errors.md; full review in logs/streams/{desktop,kernel}/INTEGRATOR-REVIEW.md.

### 2026-10-14 — ORGT-B01 device check (agent session at owner request; owner to confirm)

- **Date:** 2026-10-14
- **Commit:** `be643a7d`
- **Device:** Infinix X6882B, Android 14 (API 34), app `versionName=2.1.0-beta` (versionCode 3)
- **Tests run:**
  - Instrumented test (`IdentityKeyBindingInstrumentedTest`): PASS
    - `crypto.identityPublicKeyEncoded` strictly matches `crypto.selfSignedCertificate().publicKey.encoded` byte-for-byte (`assertArrayEquals` passed) and under SHA-256 (`identFp=F5ACB0C2AC578DE8 certFp=F5ACB0C2AC578DE8 equal=true`).
    - Negative control: unrelated EC P-256 keypair fingerprint differs from identity fingerprint.
    - Self-signed check: `cert.verify(cert.publicKey)` passes.
    - Hardware backing: `KeyInfo.isInsideSecureHardware = true`.
    - Certificate validity probe: `notAfter = Sat Oct 06 08:53:39 GMT 1951`. Platform fact: AndroidKeyStore encoded 2051 (25-year validity from 2026) using 2-digit UTCTime '51...', which parses as 1951 per RFC 5280 §4.1.2.5.1.
  - Live handshake: YES (`openssl s_client -connect 127.0.0.1:45822 -showcerts`)
    - Forwarded TCP port 45822 (discovered via `dumpsys package` `uid=10485` and `/proc/net/tcp6` listening socket `0xB2FE`).
    - Leaf cert public key SHA-256: `F5ACB0C2AC578DE80D5FCCDF4600B316147F4AF6EBC4D37A9C4D28505510E49D`.
    - Strictly matches full public key SHA-256 printed by instrumented test on device.
  - Mutation check: YES
    - Mutated `KeystoreFlashCrypto.kt` line ~51 to return fresh EC keypair: caught and failed with `java.lang.AssertionError: crypto.identityPublicKeyEncoded must match cert.publicKey.encoded byte-for-byte: arrays first differed at element [27]; expected:<-22> but was:<0>`.
    - Restored `KeystoreFlashCrypto.kt` cleanly (`git diff --stat` empty), reassembled, reinstalled `-r`, and verified test passes. Mutated build not left installed.
- **Result:** ORGT-B01 PASS (run by an agent session at owner request; owner to confirm).

### 2026-10-02 — owner-reported, group video size (GRP-01 partial)

- **Build:** not recorded (the repo HEAD that day was `367167a3`; the owner did not say which build was installed).
- **Devices:** not recorded.
- **Reported:** a video call with 3 devices and a video call with 4 devices. The owner's conclusion is that the
  realistic limit is 3 to 4 devices.
- **Recorded as:** GRP-01 PARTIAL. The "one leaves", Android PiP and log-review parts were not reported and stay
  TODO. GRP-10 added to find where video really stops being usable. GRP-09 (call size caps) is a different test and
  is untouched.
- **Not claimed:** that 5 or more devices fail (nobody reported that), or that the 3 to 4 figure holds on a LOW
  phone or on 2.4 GHz.
- **Links:** `docs/calling/GROUP-VIDEO-PLAN.md` section 8, `logs/experiments.md` (owner observation).

*(Backlog created 2026-09-29 at commit `4e71c5d`.)*

## 4zi. Evidence probes and the log export header (ADR-087, 2026-10-06)

These check the logging itself. Vocabulary and field meanings: `docs/testing/PROBES.md`.

### LOGX-01 - The Android export starts with a header and a snapshot
- **Setup:** two phones paired and connected, one group (v2) with both in it.
- **Steps:** Settings, Export logs, open the file.
- **Pass:** line 1 is `Flash log export; ...`; the next lines are `session.header` (with `build`, `device`, `local`, `tzOffsetMin`, `swarm`), `snapshot.sessions count=1`, `snapshot.session ... paired=true features=...`, `snapshot.group ... proto=v2`, `snapshot.member ... session=true`. No full device id longer than 8 characters.
- **Source:** ADR-087. **Status:** TODO

### LOGX-02 - Session and group message probes appear during normal chat
- **Setup:** as LOGX-01.
- **Steps:** A sends a group text; B replies; turn B's Wi-Fi off and on once.
- **Pass:** on A `group.msg.out recipients=1`; on B `group.msg.in ... signed=true stored=true` with a small `skewMs`; both logs show `session.down` then `session.up` for the Wi-Fi toggle.
- **Source:** ADR-087. **Status:** TODO

### LOGX-03 - A file fan-out says who got a swarm offer
- **Setup:** 3 phones, group with swarm on; A paired with B and C, B and C not paired.
- **Steps:** B sends a 20 MB file.
- **Pass:** B's log has `group.file.fanout members=2 swarmable=true` and `swarmOffers` plus `wholeFiles` plus `notReached` equals 2; C's log has `swarm.offer.in` or `group.sync.in kind=swarm_offer`. A snapshot taken right after shows each peer's `features`.
- **Source:** ADR-087, ERROR-117 (`SWM-45`). **Status:** TODO

### LOGX-04 - The desktop log opens with its header
- **Steps:** start the Windows app, open `~/.flash/desktop.log`.
- **Pass:** a `session.header app=desktop ...` line is near the top.
- **Source:** ADR-087. **Status:** TODO

### LOGX-05 - Probes contain no secrets or content
- **Steps:** after LOGX-01...03 plus an invite link share, search both exports for `flash://g`, any run of 64+ base64 or hex characters, and the text of the messages sent.
- **Pass:** nothing found in `PROBE` lines (or anywhere else, AGENTS.md section 24).
- **Source:** ADR-087. **Status:** TODO

## 4zj. Group settings review fixes (ERROR-118, ADR-088, 2026-10-07)

### GSUI-01 - Group settings opens from Group Info
- **Setup:** a v2 group, this device an active member (once as owner, once as plain member).
- **Steps:** open the group, tap the header to open Group Info (members sheet), tap "Group settings". Repeat in a legacy (`g-`) group.
- **Pass:** the settings sheet opens in the v2 group (editable for the owner or an admin, with the "Only group admins can change group rules." notice for a member); the row is absent in the legacy group and for a device that left.
- **Source:** ERROR-118. **Status:** TODO

### GSUI-02 - Invite link failure is visible, and a stale link never shows
- **Steps:** turn the group code over with "Change group code", then open "Share invite link" at once. (The failure branch needs a build whose `inviteFor` fails; it is not reachable on a healthy device, so only the stale-link half is a device check.)
- **Pass:** the sheet shows only the new link, never the old one first.
- **Source:** ERROR-118. **Status:** TODO

### GSUI-03 - Desktop has no dead Share button
- **Steps:** on the Windows app open Share invite link in a v2 group; forward a message with no forward targets available.
- **Pass:** only "Copy link" is shown; the clipboard holds a `flash://g/...` link. Android still shows both buttons and opens the system share sheet.
- **Source:** ERROR-118, ADR-088. **Status:** TODO

### GSUI-04 - Creating a group above six devices
- **Setup:** one owner device and 7 or more paired devices on the latest build, then one paired device on an old build.
- **Steps:** create a group selecting 7 peers; then select the old-build peer too.
- **Pass:** the first group is created as signed (v2) with 8 members; the second is refused with a sentence naming the reason ("Groups of more than 6 need every member on the latest Flash version" or the offline names). The count label reads "n of 20 members chosen".
- **Source:** ERROR-118, ADR-088. **Status:** TODO

### GSUI-05 - Quick taps on group settings are not lost
- **Steps:** as owner, tap the capacity "−" three times quickly (each tap is 5); flip three switches in under a second; in "This device" tap Battery "+" three times and "Keep files" "+" three times quickly.
- **Pass:** capacity ends 15 lower (or at its floor) after the sheet is reopened; all three switches hold their new value on the other member's device; Battery rose by 15 points and Keep files by 3 days; the log has one `GM-9: Updated settings` line per change with consecutive versions.
- **Source:** ERROR-118. **Status:** TODO

### GSUI-06 - Resize across 840 dp keeps a sensible detail pane (review claim, not reproduced)
- **Steps:** on a tablet or the desktop window select a transfer, shrink below 840 dp, switch to Nearby, widen again.
- **Pass:** the detail pane shows the placeholder or the item of the tab you are on, never the previous tab's item.
- **Source:** ERROR-118 (unverified claim). **Status:** TODO

### GSUI-07 - TalkBack on the Nearby radar during a scan (review claim, not reproduced)
- **Steps:** TalkBack on, open Nearby, let devices appear and disappear for 30 s while moving focus down the list.
- **Pass:** focus stays on the item the user chose; the radar canvas is not focusable.
- **Source:** ERROR-118 (unverified claim). **Status:** TODO

## 4zk. Group file: open, sender's member view, start (ERROR-119, ADR-089, 2026-10-07)

### SWO-01 - A finished received group file opens on every receiver
- **Setup:** group of at least 3 devices (Android and desktop), swarm switch on, any file 5-50 MB.
- **Steps:** send the file; every receiver accepts; when each shows done, tap the file bubble (and Open from the Transfers tab).
- **Pass:** the file opens in its viewer on every receiver; no "File not available yet". The sender can also open its own source from its bubble.
- **Source:** ERROR-119. **Status:** TODO

### SWO-02 - The sender sees who has the file
- **Steps:** as above with 3 receivers; before any accepts, while they download, and when all are done, look at the sender's bubble and expand "Who has it".
- **Pass:** before accepting each member shows "Waiting to start"; during the download each shows a percentage and MB/s that move about once a second; a member that finished shows "Has the file"; the bubble line reads "N of M have it", then "Everyone has the file"; once every piece is distributed it adds "You can go offline now". Names, not ids, are shown.
- **Source:** ERROR-119. **Status:** TODO

### SWO-03 - Leaving once everyone has it
- **Steps:** when SWO-02 shows everyone done, close the app on the sender.
- **Pass:** nothing on the receivers changes; files still open (SWO-01).
- **Source:** ERROR-119. **Status:** TODO

### SWO-04 - The first member to accept starts at once
- **Steps:** three receivers; accept on one only, wait 20 s, then accept on the second, then the third. Export logs from the sender and the first receiver.
- **Pass:** the first receiver starts moving within about a second of the tap on a LAN (`swarm.accepted` then `swarm.first_byte sinceAcceptMs` in the hundreds of ms); its percentage rises while the others have not accepted; the others join when they accept without restarting the first.
- **Source:** ERROR-119, ADR-089. **Status:** TODO

### SWO-05 - Offer prefetch does not move file data or leak into the offer card
- **Steps:** receive an offer and leave it unaccepted for a minute.
- **Pass:** the receiver's row stays an offer (Accept / Decline), shows no wait-reason line, and no bytes are downloaded (the row's bytes stay 0); the sender's list shows the member as "Waiting to start".
- **Source:** ERROR-119. **Status:** TODO

### SWO-06 - Speed and ETA on the receiver, probes in the export
- **Steps:** download a file of 50 MB or more; export the log afterwards on a receiver and on the sender.
- **Pass:** the receiver's bubble shows a speed and a falling ETA; the export has `swarm.offer.shown`, `swarm.accepted`, `swarm.first_byte`, `swarm.recv.done` (receiver) and `swarm.member.first`, `swarm.member.done` (sender), each once per file.
- **Source:** ERROR-119, PROBES.md. **Status:** TODO

### SWO-07 - A swarm-off member is told there is a file
- **Setup:** group of 3 on swarm v2; member C has the swarm switch OFF and is paired with the sender.
- **Steps:** send a 20 MB file; look at C.
- **Pass:** C receives the whole file (paired push). Repeat with C only vouched (not paired): C shows nothing live; after reconnect/catch-up C shows a file row "Group file sharing is off on this device", not a blank message (`group.sync.in kind=offer_kept_swarm_off_here`).
- **Source:** ERROR-120, ADR-090. **Status:** TODO

### SWO-08 - A member offline for hours gets the offer on reconnect
- **Steps:** switch member C off Wi-Fi; send a file from A; wait 10 min; reconnect C; accept.
- **Pass:** C shows the offer within about 30 s of the session coming up (`group.sync.in kind=swarm_offer`) and downloads it from A or B.
- **Source:** ERROR-120. **Status:** TODO

### SWO-09 - Offline more than 24 hours
- **Steps:** as SWO-08 but keep C offline for 25 h or more (under 7 days) with A or B online when C returns.
- **Pass:** C still gets the offer (`group.sync.in kind=swarm_offer`) while A or a holder is online; after 7 days it does not.
- **Source:** ERROR-120, ADR-090. **Status:** TODO

### SWO-10 - Voice note or tiny file to a member that was offline (documents a limit)
- **Steps:** while C is offline, A sends a voice note and a 10 KB file; reconnect C.
- **Pass:** record what C sees; expected limit: it may not arrive after the window (ERROR-120 limits). Any other result is information.
- **Source:** ERROR-120. **Status:** TODO

### SWO-11 - A late offer starts at once
- **Setup:** group of 4 or more on the new build; one member has the file and is NOT the sender; the sender then leaves the Wi-Fi.
- **Steps:** a device that joined the group late (or was off) comes online; accept the file offer. Export logs from it and from one holder.
- **Pass:** `swarm.first_byte sinceAcceptMs` below about 3000 ms on a LAN with the sender absent; no wait for a reconnect. The log has no gap between `swarm.accepted` and `swarm.first_byte`.
- **Source:** ERROR-121, ADR-091. **Status:** TODO

### SWO-12 - Desktop started after others finished
- **Steps:** three phones finish a file; start the desktop app afterwards; accept; keep the sender off.
- **Pass:** the desktop downloads from the finished phones at a normal LAN speed (compare the phones' `swarm.recv.done avgKBps`), and finishes without the sender returning.
- **Source:** ERROR-121. **Status:** TODO

### SWO-13 - New member of a busy group
- **Setup:** a group with more than 100 messages older than 2 days, plus one text and one file sent today.
- **Steps:** add a new member.
- **Pass:** the new member shows today's text and the file offer (`group.sync.in kind=text` and `kind=swarm_offer`); older text (over 24 h) is not shown.
- **Source:** ERROR-121. **Status:** TODO

### SWO-14 - No probe noise on restart
- **Steps:** receive a file, restart the desktop app, export/read `desktop.log`.
- **Pass:** no `swarm.accepted`, `swarm.first_byte` or `swarm.recv.done` for the old file after the restart.
- **Source:** ERROR-121. **Status:** TODO

## 4zl. Enterprise realm, radio/Bluetooth and Linux plans (docs only, 2026-10-07)

Nothing below is runnable yet: the plans are design only (`docs/ENTERPRISE-HYBRID-PLAN.md`, `docs/network/BLUETOOTH-AND-RADIO-TNC-PLAN.md`,
`docs/LINUX-PORT-PLAN.md`). Each test becomes runnable when its stage is built. Statuses stay `TODO`; `BT-00` is the only one that needs no Flash code.

### BT-00 - Radio hardware spike (do FIRST, no Flash code)
- **Setup:** one VR-N76 / UV-Pro / GA-5WB, one Android phone, one Windows PC; a serial/KISS logger (APRSDroid, WINTNC or a throwaway script).
- **Steps:** (1) pair and note whether the link is Bluetooth Classic SPP, BLE, or both; (2) try 9600 baud on UHF; (3) with KISS on, send an APRS text message to the radio and look at its LCD, with "Digital Mode" both on and off; (4) try two apps at once; (5) send 220-byte frames and time them at 1200 baud.
- **Pass:** results written to `logs/experiments.md` as an EXP entry with firmware versions; each UNVERIFIED marker in the radio plan (sections 0.2, 4.1, 4.5, 5.2) updated to measured fact or struck.
- **Source:** radio plan sections 0.2 and 8 (BT-H). **Status:** PASSED (EXP-023, 2026-10-16)

### ENT-01 - Realm gate refuses a stranger (stage E1)
- **Pass:** a strict-mode device ignores a Flash device without the realm secret on the same LAN, including inbound dials; a device with it connects. **Source:** ENTERPRISE-HYBRID-PLAN E1. **Status:** TODO

### ENT-02 - Enrol a device (stage E2)
- **Pass:** an admin-signed device cert is accepted by a second enrolled device; an uncertified device is refused. **Source:** E2. **Status:** TODO

### ENT-03 - Revoke a device and refuse it on reconnect (stage E2)
- **Pass:** after the signed revocation list reaches a node, the revoked device is refused at the handshake and its live session is dropped; the offline window is documented. **Source:** E2. **Status:** TODO

### ENT-04 - Cross-subnet connection from a roster hint (stage E3)
- **Pass:** a device on another subnet with only the signed roster and an address hint connects; session cap (24) unchanged. **Source:** E3. **Status:** TODO

### ENT-05 - Hub authenticates by identity-key challenge (stage E4)
- **Pass:** a device with a valid cert connects; a bearer string alone, or a revoked cert, is refused. **Source:** E4, H12. **Status:** TODO

### ENT-06 - Sealed 1:1 message through the hub (stage E4)
- **Pass:** two enrolled devices on different networks exchange a message; a capture of the hub's database and wire shows ciphertext only. **Source:** E4, H8. **Status:** TODO

### ENT-07 - LAN-first duplicate shows once (stage E4)
- **Pass:** a message received over the LAN and later again from the hub produces one bubble. **Source:** E4. **Status:** TODO

### ENT-08 - Mailbox TTL and quotas (stage E4)
- **Pass:** messages older than the TTL are purged; a device over its quota is refused with a clear reason. **Source:** E4. **Status:** TODO

### ENT-09 - Enrol by link with the root offline (stage E2b)
- **Pass:** a new device opens `flash://enroll?...&root=<fingerprint>` while the root key is unreachable and receives a device cert chained root -> delegation -> device; a link whose server presents another root fingerprint is refused; a used or expired token is refused. **Source:** E2b, D-E8. **Status:** TODO

### ENT-10 - Server revokes a member (stage E2b)
- **Pass:** the server's delegated key revokes a member and that device is refused on reconnect; the same key trying to revoke an admin is refused by every node. **Source:** E2b. **Status:** TODO

### ENT-11 - Server-issued admin cert is refused (stage E2b)
- **Pass:** a cert with role admin signed by a delegated key is rejected by all devices; the delegation scope is enforced from the chain, not from the server's say-so. **Source:** E2b. **Status:** TODO

### ENT-12 - Expired delegation and lapsed cert (stage E2b, D-E9)
- **Pass:** after the delegation expires the server cannot enrol; a device whose cert lapsed without renewal is refused until it renews. **Source:** E2b. **Status:** TODO

### ENT-13 - Restricted invite lists only allowed groups (stage E2c)
- **Pass:** an invite scoped to department A and group G1 enrols a device whose directory shows exactly those; the link text contains no group names. **Source:** E2c. **Status:** TODO

### ENT-14 - Hidden group is never listed (stage E2c)
- **Pass:** a hidden group does not appear in any directory response for a device outside its scope (server response captured). **Source:** E2c, D-E11. **Status:** TODO

### ENT-15 - Open join (stage E2c)
- **Pass:** an employee joins an open in-scope group in one tap and receives a membership cert. **Source:** E2c. **Status:** TODO

### ENT-16 - Request join waits for a group admin (stage E2c)
- **Pass:** the request shows as pending to the employee and as Approve/Decline to a group admin; decline leaves no cert. **Source:** E2c. **Status:** TODO

### ENT-17 - Department admin scope (stage E2c)
- **Pass:** a department admin can admit and create groups in its department and is refused in another. **Source:** E2c, D-E13. **Status:** TODO

### ENT-18 - Dashboard web login, step-up and signed audit log (stage E2c)
- **Pass:** a fresh server has no default credentials and the first admin is created only with the one-time console token (dead after use); login needs password and second factor and locks out after repeated failures; creating or revoking an admin from a stolen web session is refused without the admin device's signature; each admin action appears in a signed append-only log. **Source:** E2c, D-E12. **Status:** TODO

### GSY-01...GSY-09 - Group sync revamp
- Listed with their pass conditions in `docs/group/GROUP-SYNC-REVAMP-PLAN.md` section 4. All `TODO`; none runnable until built.

### LNX-01...LNX-10 - Linux desktop port (owner confirmed Linux as a target 2026-10-08, D-L1)
Pass conditions are in `docs/LINUX-PORT-PLAN.md` section 5 (build and CI, Secret Service key, file fallback, notifications, autostart, context menu, network band, WebRTC call, 10 GB transfer, `.deb`/`.rpm` install). All `TODO`; each needs a real Linux machine.

- **REL22-LINUX-01 — Flash 2.2.0 Linux packages.** On an x86-64 Linux desktop, verify the release
  checksums, install the `.deb` on Debian or Ubuntu and launch from the app menu, then launch the
  portable archive from a user-owned directory. On a prior install, verify upgrade/relaunch keeps
  identity and transfer history. **Status:** OWED. Archive layout, package metadata and SHA-256
  passed on the Windows host; native installation and launch were not run here. See
  [Install Flash on Linux](../install-linux.md).

- **LNX-01 (partly covered):** `KeyFileVaultTest` (10 tests, 1 skipped on Windows) passes on Windows 2026-10-08; the POSIX owner-only check (`0600`) and a clean `./gradlew :desktop:compileKotlinJvm :desktop:jvmTest` still need an Ubuntu run (push to CI or a Linux box). **Status:** TODO
- **LNX-03a (new, L0 fallback):** start `DesktopEngine` on Linux with no keyring: the identity is generated on first run (no crash), the key file (`~/.local/share/flash/identity/vault.key` on a fresh Linux install, or `~/.flash/...` if an old folder with data exists) is `-rw-------`, a restart keeps the same device id. **Source:** Linux plan C4, L0. **Status:** TODO
- **LNX-02 (new, L1 Secret Service):** on a Linux desktop session with GNOME Keyring (Ubuntu/Fedora), then again with KDE/KWallet (or KeePassXC as the Secret Service provider). Steps: start Flash from a terminal with no prior state; quit; start again. **Pass:** first start creates no `identity/vault.key`; `seahorse` (or `secret-tool search application flash`) shows one item `Flash identity key` with `application=flash`, `account=identity-master-key`; the second start keeps the same device id; log has no `keyring` failure line. Then lock the keyring and start: the unlock prompt appears; dismissing it must not crash the start (an existing keyring-sealed identity cannot be opened without the keyring, so record exactly what the app shows). Then run with no session bus (`env -u DBUS_SESSION_BUS_ADDRESS`): it falls back to the key file. **Note to record:** a blob sealed with the key file stays tagged `0x01` and is opened from the file, so switching tiers later does not lose the identity. **Source:** ADR-092 update (L1). **Status:** TODO
- **LNX-04a (new, L1 paths):** fresh Linux install: state is in `~/.local/share/flash` and received files in `~/Downloads/Flash` (or the folder `xdg-user-dir DOWNLOAD` prints, after changing it in `~/.config/user-dirs.dirs`). With `XDG_DATA_HOME=/tmp/xdg` set, state moves there. With an existing non-empty `~/.flash` and an empty XDG folder, `~/.flash` keeps being used and nothing is copied. Windows is unchanged (`%USERPROFILE%\.flash`, `FlashReceived`). **Source:** Linux plan C8, L1. **Status:** TODO
- **LNX-05 (new, ERROR-122 discovery storm):** on the Linux laptop with the fixed build, run the app with two networks up (Wi-Fi plus USB tether or Ethernet), wait 2 minutes, then unplug and replug one network twice. **Pass:** memory stays flat (`top`/`htop`, well under 1 GB for the JVM), `desktop.log` has no `requestServiceInfo(... ) failed` lines and at most a few `Forcing mDNS browse restart` lines, no `mDNS resolve ceiling reached` warning, all other devices stay listed. Repeat with `-Xmx1g` if a heap problem is suspected. **Source:** ERROR-122. **Status:** TODO

The radio plan's `BT-01`...`BT-08` remain listed in that plan (section 9); copy them here when the owner confirms the radio link (D-E6). Source of record: `docs/ENTERPRISE-HYBRID-PLAN.md` section 8.

### 4zm. Linux notifications, call-end crash, refused group offers (ERROR-123, ERROR-124, 2026-10-08)

- **LNX-06 (native Linux notifications, plan L2):** on the Linux laptop (GNOME, then KDE if available) receive a chat message, an attachment (a voice message) and a group message while Flash is minimised, and once with `notify-send` removed from PATH. **Pass:** the banner is the desktop's own (app name Flash, title = sender or group, body readable, `&` and `<` in the text shown as typed), it stays in the notification shade, a received voice message raises ONE banner (no extra "Transfer Complete"), and `desktop.log` has `Posting desktop notification` and no `D-Bus notification failed` (or, if it does, the `notify-send` fallback still shows it). The old tray popup no longer appears. **Source:** `LinuxNotifier`, `DesktopNotificationManager`, ADR-093. **Status:** TODO
- **LNX-07 (ERROR-123 crash):** on the Linux laptop join a 3-device group video call and let one other device hang up (5 times; also with the Linux window on the call screen and with it minimised). **Pass:** Flash stays up every time, no `hs_err_pid*.log` appears, the log shows `Leg ... closed` and no `removeSink failed`. If it crashes, keep `hs_err_pid*.log` and `desktop.log`. **Status:** TODO
- **GNOT-01 (ERROR-124, refused group offer):** device X paired only with phone A. Phone B (paired with A, not with X) makes a group and adds A; A adds X. **Pass:** X shows a notification titled with the group name saying A added it but it is not paired with the owner; it appears once, not once per message; the group still does not appear on X; after X pairs with B (or uses an invite link) the group shows. **Status:** TODO
- **GNOT-02 (adder feedback):** on A (a member that is not the owner) add X to the group. **Pass:** a toast or snackbar says X can only join if also paired with the owner. As the owner, adding a device paired with you shows nothing extra. Make `addGroupMembers` fail (no live key) and check the failure text is shown. **Status:** TODO


### 4zn. Group-call video heights (ADR-098) and Transsion background delivery research (2026-10-08)

Owed from `docs/network/TRANSSION-BACKGROUND-DELIVERY-RESEARCH.md` (HIB-01…HIB-04 already exist above) and ADR-098.

- **VID540-01 (CPU after the 540p change, EXP-021):** on the same Windows laptop, same two peers, start a group video call, wait 2 minutes, read `CALL_DIAG: proc cpu=` for 2 minutes. **Pass:** `camera asked 960x540@30` in `GROUP_CALL: acquire media`, `vout` height 540 on the leg line, and steady `proc cpu` clearly below the 240-250 % of EXP-021 (record the number; "clearly" is the owner's call, the estimate was 180-220 %). Repeat with the camera preview tile shown. **Status:** TODO
- **VID540-02 (tiers):** a MEDIUM or LOW phone joins the call with a HIGH laptop. **Pass:** the phone logs `camera asked …x360`; the laptop sends it 360p (`vout 360`) and the phone sends 360p to the laptop; the laptop shows 540p only for peers that ask for it. **Status:** TODO
- **VID540-03 ("Send 360p" action and setting):** during a call let the CPU banner appear (or turn on Settings → Calls → "Send smaller video in groups"). **Pass:** the banner action reads **Send 360p**, tapping it turns the setting on, and the leg line shows `vout 360` within 2 samples, with one watcher and with three. The setting subtitle reads "Your video goes at 360p to everyone…". **Status:** TODO
- **VID540-04 (struggling device):** make a HIGH device struggle (thermal or sustained CPU). **Pass:** its `video request` frames ask for 360 (was 540). **Status:** TODO
- **HIB-05 (freeze detector idea, no code yet):** when the Hiber freezer is believed to be off for Flash, leave the screen off for 10 minutes with a peer sending a message every 30 s. **Pass:** the messages arrive within 60 s each and `adb logcat | findstr "Hiber.*transfer.flash"` shows no `freeze uid`. Record which of the reported switches (see research §4) were needed. **Status:** TODO
- **HIB-06 (BLE wake probe):** a throw-away build that associates two phones through the Companion Device Manager and observes BLE presence; screen off on the Infinix for 10 minutes while the other phone advertises. **Pass:** `CompanionDeviceService.onDeviceAppeared` (or the Android 14 equivalent) is logged while `Hiber … freeze uid` is NOT logged, or the unfreeze is logged with a reason that is not `appToTop`. **Fail is a result too:** it closes option C in the research. **Status:** TODO
- **HIB-07 (FCM wake probe, only if the owner allows FCM):** a high-priority data message sent to the frozen Infinix. **Pass:** a log line in the app within 10 s and a Hiber unfreeze with a reason that is not `appToTop`. **Status:** TODO (blocked on an owner decision)
- **HIB-08 (OEM contact):** ask Transsion whether an enterprise whitelist or build exists. **Pass:** a written answer in the research doc. **Status:** TODO
- **HIB-09 (stay awake while charging):** Infinix on a charger with "Stay awake" on (developer options), screen on and dimmed or locked-with-screen-on, 10 minutes, a message every 30 s from a peer. **Pass:** no `freeze uid` lines and every message arrives in 60 s. **Status:** TODO


## 4zm. Shared engine refactor review fixes (ERROR-125, ADR-099, 2026-10-08)

All unit-tested; none device-verified. Source for every case: ERROR-125 / ADR-099.

- **ENG-01 (desktop resumed receive on a full disk):** Windows desktop receiving; start a large file from a phone, kill the phone app mid-transfer, fill the desktop volume so the remainder cannot fit, relaunch the send. **Pass:** the transfer is refused by name ("not enough space", `admitIncoming` refusal in the log) before any chunk is written; no half-written file grows. **Status:** TODO
- **ENG-02 (desktop resume progress):** same setup with enough space. **Pass:** after the resume the bar starts at the already-received share, not 0 %, before the first ack. **Status:** TODO
- **ENG-03 (Android resumed receive, peer drops again):** phone receiving from a laptop; interrupt, resume (retry branch), then switch the laptop's Wi-Fi off during the resumed transfer. **Pass:** within the disconnect window the row becomes Failed ("peer disconnected"), not stuck at Transferring; logcat shows `cleanupInbound` for that transfer id and no open-handle leak after 3 repetitions. **Status:** TODO
- **ENG-04 (disk full while finishing):** fill the receiver's storage so the final flush fails, from a peer that sends a whole-file hash and from an older peer that does not. **Pass:** the row is Failed and the partial file is removed in both cases; the sender never shows "verified". **Status:** TODO
- **ENG-05 (malformed swarm announcement):** with two test builds (or a debug injector) have a group member send a swarm announcement whose `root` is `zz`. **Pass:** the receiver logs one WARN naming only the root length, does not crash, and a following valid announcement still starts a download. **Status:** TODO
- **ENG-06 (33 receives in one process):** receive 40 small files (or voice notes) one after another without restarting the app. **Pass:** all 40 are accepted; no `SESSION_FULL` reject in the log. **Status:** TODO
- **ENG-07 (two same-named files at once, Android):** send `image.jpg` twice at the same time from two peers into one folder. **Pass:** the received files are `image.jpg` and `image (1).jpg`, neither replaced; an existing user file of that name is never overwritten. **Status:** TODO
- **ENG-08 (keystore failure at boot must not wipe chat):** on a device where Keystore is slow after boot (cold start right after reboot, or an OEM that fails the first unwrap), open the app 5 times in the first minute. **Pass:** chat history is never quarantined by a transient failure; a real key loss still recovers with a fresh database and a notice. **Status:** TODO
- **ENG-09 (long CJK file name):** send a file whose name is 100 CJK characters. **Pass:** the receiver stores it under a shortened name that keeps the extension, on Android and Windows; no sink-creation failure. **Status:** TODO
- **ENG-10 (desktop auto-accept gate):** desktop with `autoAcceptIncoming` enabled in the host config; send a file from an unpaired LAN peer and from a paired one. **Pass:** the unpaired offer waits for the user; the paired one is accepted. **Status:** TODO
- **ENG-11 (desktop close during boot):** start the desktop app and quit within 2 s, ten times. **Pass:** no orphan process, the WS port is free immediately after exit, no `ready` log after the close log. **Status:** TODO
- **ENG-12 (owner check across group files):** receive a group file by swarm from a member while a 1:1 transfer is open; pause, resume and cancel both from their senders. **Pass:** controls apply only to the owning peer's transfer; no group-swarm row is ignored because its peer is a group id (watch for `Ignored transfer control ... belongs to another peer`). **Status:** TODO
- **ENG-13 (flaky swarm interop test, pre-existing):** `SwarmInteropTest.testSwarmInteropThreeEndpointsOriginDropAndRejoin` fails intermittently ("Converged bitfield must still be incomplete while origin is offline"). Measured 2026-10-08 by repeated single runs: clean `HEAD` 2 of 28, current tree 2 of 17, current tree with the old per-frame dispatch 1 of 16: the same rate, so not caused by the ERROR-125 work. Suspected cause (not proven): the test samples `unionAtDisconnect` from the fake DAO right after the sessions drop while the persist worker can still land pieces that arrived before the drop. **Pass:** after the test waits for the DAO count to stay unchanged for 500 ms before sampling, 30 consecutive runs pass. **Status:** TODO

## 4zo. Screen share in calls (ADR-102, 2026-10-09)

Common setup unless stated: Windows laptop (desktop build from this tree) presenter; one Android phone (this build) as a watcher; capture the app log from before pressing Share on every device (grep `SHARE` / `CALL`). Source for all: ADR-102, `docs/calling/SCREEN-SHARE-DESIGN.md`, `docs/reports/2026-10-09-screen-share.md`.

### SHARE-01 - Windows screen to a phone (1:1)
Setup: video call laptop <-> phone. Steps: More -> Share screen -> pick the screen -> Share. Pass: the phone shows the laptop screen letterboxed with
"<name> is presenting" within 3 s; the laptop shows the "You are sharing - Stop" strip; log shows ss=1 sent. Status: TODO

### SHARE-02 - Indicator and stop
Steps: while sharing open the More panel, the picker, a chat; press Stop on the strip, then share again and stop from More. Pass: the strip is visible
in every state and never after Stop; the phone returns to the camera or the avatar within 3 s. Status: TODO

### SHARE-03 - Legibility of 10 pt text
Steps: share a document with 10 pt text; look at it on the phone (and on a desktop watcher). Pass: readable without zoom at rung 0 and still readable
at the lower-quality choice; record which rung the log reports. Status: TODO

### SHARE-04 - CPU camera vs share at 1, 2 and 4 watchers (EXP-024)
Setup: group call, laptop plus up to 4 watchers. Steps: camera 540p for 3 min per watcher count, then a share of a text document for 3 min per count. Pass:
a table of presenter CPU %, bitrate, fps, qualityLimitationReason per run; share CPU <= camera CPU at every count, or the gap is recorded and the
ladder revised. Status: TODO

### SHARE-05 - Watcher cap and strain
Steps: on a MEDIUM-tier presenter add a 4th watcher; run a CPU stressor. Pass: the 4th watcher is told "busy"; the share steps one rung down with the
hint "Your computer is busy, so the picture is smaller", and steps back after the load ends. Status: TODO

### SHARE-06 - Stop share does not crash (Windows and Linux)
Steps: share, then Stop, 10 times each on Windows and on Linux (X11); also hang up while sharing. Pass: no native crash, no hs_err file, no hang; the
log shows the close order (senders, sinks, source). Status: TODO

### SHARE-07 - Camera -> share -> camera
Steps: camera on, start a share, stop it. Pass: the camera comes back on by itself and the peer sees it; if the camera was off before the share it
stays off. Status: TODO

### SHARE-08 - Wayland picker
Setup: Linux laptop on Wayland. Steps: open the picker, choose the one entry "Choose in the system dialog". Pass: the system dialog opens, the choice
is shared; cancelling the dialog leaves the call unchanged with the notice "Sharing could not start". Record the compositor and portal versions. Status: TODO

### SHARE-09 - One presenter and take-over
Setup: three devices, two desktops. Steps: desktop A shares; desktop B shares and confirms. Pass: A stops with "B started sharing, so yours stopped";
everyone shows B; B stops and A's share is not resurrected. Also: B hangs up while presenting, the others return to normal. Status: TODO

### SHARE-10 - Closing the shared window
Steps: share a window, close it. Pass: record what happens (frames stop / black / error). Required outcome: the call survives and the presenter can stop
the share; file the exact behaviour in ERROR-137. Status: TODO

### SHARE-11 - Resize / move the shared window
Pass: the picture follows the window without a crash; the receivers re-letterbox. Status: TODO

### SHARE-12 - Mixed builds
Setup: one device with a build from before this change in the call. Pass: the old build shows the share as the presenter's camera, nothing else
changes, no crash on either side; an old presenter never blocks a new one. Status: TODO

### SHARE-13 - Late joiner and rebuilt leg
Steps: a third person joins while A is presenting; kill the Wi-Fi of a watcher for 15 s and restore. Pass: the late joiner sees the share without the
presenter doing anything; the rebuilt leg shows the screen, not the camera. Status: TODO

### SHARE-14 - Call ends / app closes while sharing
Steps: the other side hangs up; separately close the app window while sharing. Pass: no crash, the capture stops (screen-capture indicator of the OS
disappears), the camera is free for the next call. Status: TODO

## 4zp. Radio link tooling (BT-00 updated, BT-09..BT-17, 2026-10-09)

### BT-00 - Radio hardware spike (UPDATED 2026-10-09: tooling now exists)
- **Setup:** radio paired in Windows (Outgoing COM port noted), the Flash checkout, optionally a second radio/PC and a monitor receiver. Commands: `./gradlew :desktop:radioLinkTest`, `./gradlew :desktop:radioLinkTestCli -PradioArgs="--list"` (full list in `docs/reports/2026-10-09-bluetooth-radio.md` section 8).
- **Steps:** report section 8 steps 1 to 12 (list ports, simulated run, open the real port, KISS on, KISS/AX.25/Flash frames, two-station burst, two apps, power cycle, optional 9600, export logs).
- **Pass:** the exported logs plus the answers to the plan's open questions (Classic SPP vs BLE, KISS accepted, LCD behaviour with Digital Mode on/off, 220-byte frame accepted, goodput) written to `logs/experiments.md` as EXP-023; each UNVERIFIED marker in the radio plan (sections 0.2, 4.1, 4.5, 5.2) updated to measured fact or struck.
- **Source:** radio plan sections 0.2 and 8; ADR-101. **Status:** PASSED (EXP-023, 2026-10-16)

### BT-09 - Spike window opens and the simulated radio runs (no hardware)
- **Setup:** the dev laptop. **Steps:** `./gradlew :desktop:radioLinkTest`; click Simulated radio, the three test buttons, a burst of 3. **Pass:** window readable (no clipped controls at 1100x820 and at a smaller window), feed and raw panes fill, the burst result shows `acked=3`, Export log writes a file that starts with `# Flash radio link test`. **Source:** `docs/ui/radio-link-test.md`. **Status:** TODO

### BT-10 - KISS transparency through the real TNC
- **Setup:** BT-00 steps 3 and 4. **Steps:** send the KISS test frame (bytes 00..DB..C0..DB, 220 B). **Pass:** a monitor receiver decodes an AX.25 UI frame from BT00A with exactly the 220 information bytes in order (C0 and DB intact). **Source:** `RADIO-WIRE-FORMAT.md` section 3. **Status:** TODO

### BT-11 - A full 220-byte Flash frame is accepted and heard
- **Steps:** send the Flash 220-byte payload. **Pass:** the monitor shows a 236-byte AX.25 frame, PID F0, information starting `F1 11`; the second station's feed shows `flash-rx kind=PING body=192B` when both use the test key. Record the largest frame the radio accepts if 236 fails. **Source:** plan 6.0 item 1. **Status:** TODO

### BT-12 - Burst goodput and round trip at 1200 baud (feeds EXP-023)
- **Setup:** two stations (role A burst, role B `--listen 300`). **Steps:** burst 5 x 192 B, then 5 x 50 B. **Pass:** `acked` equals sent (or the loss is explained), and RTT min/median/max and goodput B/s are recorded in EXP-023 next to the pacing defaults; the defaults (300 ms TXDELAY, 500 ms gap, 1500 ms jitter) are kept or changed with the number as the reason. **Status:** TODO

### BT-13 - Link loss and reconnect
- **Steps:** BT-00 step 10 (radio power cycle) and a second variant: walk out of Bluetooth range and back. **Pass:** the status shows waiting then connected without restarting the tool, sends during the outage return LinkDown (feed), log has `radio.link.down reason=...` then `radio.link.up`. **Status:** TODO

### BT-14 - One app at a time
- **Steps:** BT-00 step 9. **Pass:** which app keeps the radio is written down; whether the radio's own app can coexist is recorded. **Status:** TODO

### BT-15 - Station label rotation (privacy)
- **Steps:** send the Flash 220-byte payload, wait 16 minutes, send again, compare the AX.25 source callsign on the monitor. **Pass:** the callsign differs between the two frames and is never a real callsign; (and with the other station: both frames decode). **Source:** plan E7. **Status:** TODO

### BT-16 - Android RFCOMM to the radio (BLOCKED: needs a debug entry)
- **Why blocked:** `AndroidBluetoothCatalog` exists but nothing in the app calls it. Build a debug screen first. **Pass when built:** on Android 12+ the permission prompt appears once ("Nearby devices"), the radio is listed as a paired device, `openRfcomm` connects with the SPP UUID and bytes flow; on Android 11 or lower there is no runtime prompt. **Status:** TODO

### BT-17 - Flash-to-Flash over RFCOMM (BLOCKED: not built)
- **Why blocked:** only `StreamFramer`, the UUID constants and ADR-101 exist. Replaces plan test BT-03 once built. **Status:** TODO

## 4zq. Group history sync (ADR-100, 2026-10-09)

This section supersedes the one-line GSY-01...GSY-09 stub in 4zl (kept there, not deleted).

### GSY-01...GSY-12 - Group history sync (ADR-100, 2026-10-09; unit-tested, none device-verified)
Setup for all: phones A and B plus one desktop in one signed v2 group; a third phone C joins later. Source: ADR-100, `docs/reports/2026-10-09-group-sync.md`, `docs/group/GROUP-SYNC-REVAMP-PLAN.md` section 4.

- **GSY-01 (join card, default):** A and B exchange messages and a file over several days (or seed 40 old messages). C joins by invite. **Steps:** open the group on C. **Pass:** the card "Catch up on this group?" shows once with 30 days selected and Include files on; "Catch up" starts the banner "N of about M"; messages from the last 30 days arrive; the card does not come back after a restart. **Status:** TODO
- **GSY-02 (clamp):** admin sets the ceiling to 7 days, then C joins. **Pass:** the card offers None, 24 hours, 7 days only; footer "This group shares up to 7 days."; nothing older than 7 days arrives. **Status:** TODO
- **GSY-03 (NONE):** ceiling Nothing, then C joins. **Pass:** the card reads "This group does not share earlier history" with OK only; no messages and no file offers arrive; "Load older messages" is hidden. **Status:** TODO
- **GSY-04 (returning member, S2):** C offline for 3 days while A and B chat on each of the 3 days. **Pass:** after reconnecting C has every message of all 3 days (not just the last 24 h); log shows a request with `windowMs` of at least 7 days. **Status:** TODO
- **GSY-05 (cursor gap, S1):** C receives a live message while it is missing older ones from A. **Pass:** the older ones still arrive from A after reconnect (log: request starts at the watermark, not after the newest row). **Status:** TODO
- **GSY-06 (paging and resume):** 600+ messages on A; C joins with 30 days; kill C's session (Wi-Fi off) in the middle. **Pass:** banner "N of about M" advances in steps of 100; after reconnecting it resumes from the last whole page (no restart from zero) and ends with all rows once, no duplicates; the banner disappears. **Status:** TODO
- **GSY-07 (admin control):** a second admin (ROLE_ADMIN) and a plain member open Group Settings. **Pass:** both admins see the five-chip ceiling picker and a change reaches the others within a minute; the plain member sees only a read-only sentence. **Status:** TODO
- **GSY-08 (mixed fleet):** one device on a build without ADR-100 in the group. **Pass:** chat and normal catch-up still work between old and new devices; the old device keeps its previous window when the ceiling is not D30 (record it). **Status:** TODO
- **GSY-09 (retention):** leave A with default retention for 35 days of messages. **Pass:** text younger than 30 days is still on A and served to C; nothing prunes it. **Status:** TODO
- **GSY-10 (Load older messages):** C chose "None" or 24 hours on the card. **Steps:** Group Settings, Load older messages, 30 days, Load. **Pass:** older messages arrive (within the ceiling); a ceiling of 7 days offers at most 7 days; the row is hidden for NONE. **Status:** TODO
- **GSY-11 (no files):** C joins choosing 30 days with Include files off, then once with "None". **Pass:** no file offers appear in either case; with files on, file offers from the last 7 days appear. **Status:** TODO
- **GSY-12 (card UX):** card on phone and desktop, dark mode, large font, reduced motion, TalkBack/keyboard. **Pass:** chips wrap, minimum 48 dp targets, selected chip announced "selected", Tab order chips then switch then buttons, no animation under reduced motion, text readable in both palettes. **Status:** TODO

### 4zs Fix round: screen share and radio (2026-10-09)
- SHARE-15 No-frame watchdog. Setup: Windows presenter, a share source that produces no frame (a minimised window if the capturer then sends nothing). Steps: start sharing, wait past ShareLadder.FIRST_FRAME_TIMEOUT_MS. Pass: the share ends with the "no picture" notice, the camera returns, the viewer's tile goes back to the camera, a new share can start; log has "no frame within". Source: ERROR-138. Status: TODO
- SHARE-16 Hang up while sharing, 20 times (Windows, then Linux). Pass: no native crash, no `hs_err`, capture closed each time. Source: ERROR-140, ERROR-123 class. Status: TODO
- SHARE-17 Take-over after a skewed clock. Setup: three devices in a call, one with its clock set 30 days ahead. Steps: the skewed device shares, then a second device starts a share. Pass: the second device becomes the presenter on all three, the skewed one stops. Source: ERROR-139. Status: TODO
- SHARE-18 Android presenter tuning (UNBLOCKED 2026-10-24: the Android presenter now exists, see SHARE-MOB-*). Steps: share, stop, check the camera sender degradation preference is back to balanced. Source: S6. Status: TODO
- SHARE-19 Lost ss=0 in a group. Setup: three devices; the presenter stops while one viewer's signalling is down, then it recovers. Pass: the viewer drops the presenter claim within one status round. Source: ERROR-141. Status: TODO
- BT-18 Radio that connects and drops. Setup: a serial radio that accepts the open then resets (or a wire pulled right after open). Pass: the Waiting retry delays grow (1 s, 2 s, 4 s ...) in the log. Source: ERROR-142. Status: TODO
- BT-19 Stuck write on Android RFCOMM (BLOCKED: no debug entry yet, see BT-16). Steps: power the radio off mid-write, stop the driver. Pass: stop returns within about 1 s. Source: ERROR-143. Status: TODO
- BT-20 Desktop window stays responsive while listing a hanging Bluetooth virtual COM port (Windows). Pass: the window repaints during Refresh. Source: ERROR-145. Status: TODO
- MEDIA-01 Linux without libpulse (container or after removing it). Steps: start Flash desktop, start a call. Pass: no java.lang.Error, no crash; log says "unavailable ... treating as no devices"; the call reports no microphone. Source: ERROR-167. Status: TODO

## 4zt. Fixes: group sync, transfer, security (2026-10-09)

### GSY-13...GSY-16, HARD-01...HARD-05 - Sweep fixes (2026-10-09, unit-tested, none device-verified)

- **GSY-13 (ceiling and old build):** admin on this build sets ceiling "7 days"; a phone on a build from before ADR-100 receives it. Pass: that phone
  still shows the new join policy / member cap and keeps its own history window; no "settings refused" log. Source: ERROR-148, ADR-105. Status: TODO
- **GSY-14 (one holder):** new member joins a group of 4+ online members. Pass: log shows one holder asked at a time, each message arrives once.
  Source: ERROR-149, ADR-106. Status: TODO
- **GSY-15 (dead holder):** same, but the first-asked holder is switched to airplane mode mid-catch-up. Pass: the next holder is asked after about
  45 s and the history completes within 3 min. Source: ADR-106. Status: TODO
- **GSY-16 (hammering requester):** repeat the catch-up button quickly 40 times. Pass: no crash, holder log shows dropped requests after 30 in 10 s.
  Source: ERROR-150. Status: TODO
- **HARD-01 (chunk rows):** send and receive a 1 GB file, restart the app. Pass: `transfer_chunks` has no rows for the finished transfer and the
  start-up log shows the purge line. Source: ERROR-151. Status: TODO
- **HARD-02 (write failure):** receive a file into a full or removed storage location. Pass: the row is Failed with the "could not be saved" text,
  the sender stops. Source: ERROR-152..154. Status: TODO
- **HARD-03 (measure):** stall 45 s / episode 3 min on a slow holder. Source: ADR-106. Status: TODO
- **HARD-04 (identity key):** reboot a device and open the app immediately several times. Pass: pairings survive, no regenerate log. Source: ERROR-155.
  Status: TODO
- **HARD-05 (group hardening):** admin removes/demotes via crafted cert is not reproducible on device; check that join via invite, member add by a
  member and proof still work. Source: ERROR-156. Status: TODO

### 4zr Release 2.1.0-beta smoke checklist and hardening (2026-10-09)
- REL-01 Install the signed APK over a clean phone; app starts; `apksigner verify --print-certs` matches the recorded key. Status: TODO
- REL-01b (PERF-A04) Run `tools\build-release.ps1 -Target android`; the `dist\<ver>\` folder holds the universal and one signed APK per ABI, all with the same `versionCode`; `apksigner verify --print-certs` matches the recorded key on each; install `Flash-<ver>-arm64-v8a.apk` on an arm64 phone and update over it with the same file; then run the script a second time unchanged and confirm it still ships fresh files (it deletes the output folder first). Source: ADR-232 item 9, PERF-A04. Status: TODO
- REL-02 Install Flash-2.1.0.msi on Windows; start; pair with the phone; send a file. Status: TODO
- REL-03 Consumer from JitPack (tag v2.1.0-beta, JDK 17): resolve core-calling for Android and JVM; build. Status: TODO
- REL-04 FileProvider: open and share a received file, a voice note, a camera capture and an exported log on a phone. Pass: no IllegalArgumentException "Failed to find configured root". Status: TODO
- REL-05 Lint: `./gradlew :app:lintRelease` clean; no MissingPermission after the Bluetooth removal. Status: TODO
- REL-06 `unzip -l desktop/build/libs/*.jar | grep -i RadioLinkTest` empty; `:desktop:radioLinkTestCli -PradioArgs="--list"` lists ports. Status: TODO
- REL-07 Generated third-party notices list jSerialComm (Apache-2.0 election) and com.transfer.flash:webrtc-kmp. Status: TODO
- HARD-20 R-02 on two phones: dial a paired peer by id while another paired peer answers (hotspot IP swap). Pass: log "dial rejected", no session registered. Status: TODO
- HARD-21 R-05: from a test app send ACTION_SEND with a file:// URI into Flash private storage and a content://<package>.fileprovider URI. Pass: nothing offered. Status: TODO
- HARD-22 R-20: save the same image twice in one millisecond (script) on desktop; two files exist. Status: TODO
- HARD-23 R-11: a peer (test client) sends a fragmented text with a ping between fragments. Pass: message delivered, session stays up. Status: TODO
- HARD-24 CI run on dev after these edits is green, including `:app:lintDebug`. Status: TODO

## 4zu. Linux: leave and rejoin a group call (ERROR-168, 2026-10-09)

### LNXCALL-01 - Rejoin after leaving a group call on Linux
- Setup: Linux laptop with the build that has `NativeCallWatchdog` plus two other devices in one group video call; run the app from a terminal so stdout is kept.
- Steps: join, wait for video, hang up, rejoin 10 s later, repeat twice. During any wait longer than 5 s run `eu-stack -p <pid>` (or `gdb -p <pid> -batch -ex 'thread apply all bt'`) and `pactl info`.
- Pass: every leg reaches `ice=Completed` within 3 s of the Answer on every rejoin; no `CALL_STALL` line above 2 s. A FAIL is expected today: keep the `CALL_STALL` lines, the stack and the stdout `[webrtc-jvm]` lines for the root cause.
- Source: ERROR-168. Status: TODO

## 4zv. Transsion: daemon-process probe and set-up guide (HIB-10, HIB-03, 2026-10-09)

### HIB-10 - Does a second process (`:lan_daemon`) survive the Hiber freezer?
- Why: the owner wants the engine moved into an isolated daemon process. ERROR-074 logged `freeze uid: com.transfer.flash`; a second process shares the UID, so this probe is expected to freeze too. Measure BEFORE moving any engine code.
- Setup: Infinix/Tecno phone (Android 14), the DEBUG build from this commit (the probe is not in release), USB debugging, charger optional. Run the app once so it is installed; do NOT apply the Phone Master switches first (baseline).
- Steps: 1) `adb shell am start-foreground-service -n com.transfer.flash/.debug.DaemonProbeService` 2) `adb logcat -v time DAEMON_PROBE:I Hiber:* *:S` and leave it running 3) confirm `seq` climbs once a second with a different `pid` from the app's 4) press power to turn the screen off, wait 3 minutes, turn it on 5) repeat with the Phone Master switches from the guide on (the app's Settings > Background transfers opens the guide).
- Pass for "the daemon helps": during screen-off the beats continue at gapMs about 1000 with no `THAWED` warning. FAIL for the idea (expected): beats stop about 10 s after screen-off, a `THAWED after Nms` warning appears at screen-on, and a `Hiber ... freeze uid` line appears near the stop. Record which, with the phone model and firmware, in the Results log.
- Source: `docs/network/TRANSSION-BACKGROUND-DELIVERY-RESEARCH.md` (section 7), ERROR-074. Status: FAIL for the idea (run 2, 2026-10-09, baseline without switches); pass 3 with the Phone Master switches still TODO
- **Run 1, 2026-10-09 ~19:46-19:56, owner's Infinix, Android 14, uid 10482, first probe build:** `:lan_daemon` (pid unchanged afterwards, so frozen/suspended, not killed) logged `THAWED after` 79428, 39451, 25320, 20419, 35831, 59461, 78820, 5846 ms (run 2: 9401 ms, new pid 29389). Why it is not conclusive: that build measured with `elapsedRealtime` (keeps counting while the CPU is suspended), held no wake lock, did not log screen state, and the logcat filter `Hiber:*` matched nothing (the real tag is `Hiber/sceneManager`). So the gaps could be plain device sleep, not the freezer.
**Run 2, 2026-10-09 20:00-20:08, Infinix X6882B, Android 14, uid 10482, charger connected, NO Phone Master switches (baseline), probe v2, full evidence from `adb logcat`:**
- A: probe started with `adb ... --ez wakelock true`, no Flash screen open, screen ON and `interactive=true`: `Hiber/appStateMachine uid:10482 enter FrozenState` and `Hiber/sceneManager freeze uid: 10482 com.transfer.flash` exactly 5 s after the start. Hiber also force-released the probe's PARTIAL_WAKE_LOCK (`Hiber/proxyWakeLock ... ForceReleaseWakeLock`). The probe logged 5 beats and nothing more until `startService` unfroze it. A foreground service, `deviceidle whitelist` entry (`user,com.transfer.flash,10482`) and a wake lock did not prevent it.
- B: Flash opened in the foreground, probe running, 33 beats at 1000 ms. Screen off at 20:07:04 -> `freeze uid: 10482 pids:[32470, 31439]` 3 s later (32470 = `:lan_daemon`, 31439 = the main process: both frozen together), brief unfreeze/refreeze cycles on `transBinder`, then frozen until the screen was turned on: `LATE BEAT gapMs=76479 upGapMs=76479: NOT SCHEDULED while CPU awake (frozen/throttled)`. The uptime gap equals the elapsed gap, so the CPU was awake and a wake lock was held: this is the freezer, not device sleep.
- **Verdict: HIB-10 FAIL for the idea.** The freezer acts on the UID, so a second process gives no protection; moving the engine into `:lan_daemon` is rejected (failed approach). Run 1's gaps were the same freeze, released by other apps/system events (`transBinder`, `startService`, `appToTop`).
- Not yet measured: the same run with the guide's Phone Master switches on (HIB-10 pass 3).
- **Pass 3, 2026-10-09 20:08-20:22, same phone, with the owner's switches on (battery exemption, Smart Power Saving/Power Boost off, auto-start "App Launch" Allowed, not in any user-facing Freezer) AND Flash switched OFF in Phone Master > Lock screen cleanup (it was ON; 53 -> 52 apps):** still `freeze uid: 10482 pids:[32470, 31439]` 3 s after screen-off and a 104 s `LATE BEAT ... NOT SCHEDULED while CPU awake`. So none of the per-app switches reachable on XOS 14.5 stopped the freeze. Android side is already exempt: `appops` START_FOREGROUND allow, standby bucket 5 (EXEMPTED), `deviceidle whitelist` has the app.
- **Firmware facts (X6882B-H8915STU-U-OP-250311V392, xos14.5.0, Phone Master 6.3.3):** the launcher has NO Freezer menu in Desktop settings (the guide's old step does not exist here); auto-start lives in `com.cyin.himgr.autostart.AutoStartActivity` (titled "App Launch"); the guide's old `com.transsion.phonemaster.*` class names did not exist, fixed in `OemBatteryOptimizationHelper`. Settings has `griffin_policy_version=4.1.98` (a cloud policy) and `cached_apps_freezer=device_default`. `dumpsys hiber` fails with FAILED_TRANSACTION (no readable allow-list from adb).
- **Lead, NOT yet tested (HIB-11):** Hiber thaws a frozen UID on network packets for some apps (`unfreeze uid ... com.facebook.katana reason:packet`) and logs `watch app network uid=...`. In pass 1-3 Flash had no inbound traffic, so it only thawed on `activity`/`appToTop`/`LcdOn`/`transBinder`/`startService`. Test: peer (the Windows app) connected to the phone, phone screen off, send a message/ping from the peer every 30 s for 3 min; count `unfreeze uid: 10482 ... reason:packet` and whether the phone receives it.
- **Run 2 procedure (probe v2, logs `upGapMs`, `interactive`, `idle`, `wakeLock`, screen ON/OFF):** `adb shell am start-foreground-service -n com.transfer.flash/.debug.DaemonProbeService --ez wakelock true`, then `adb logcat -v time | findstr /i "DAEMON_PROBE Hiber"`. Screen off 3 min, screen on. Read each `LATE BEAT`: `CPU WAS SUSPENDED` = the device slept (wake lock was not held); `NOT SCHEDULED while CPU awake` with a wake lock held and a `Hiber ... freeze uid` line near it = the freezer, the idea fails. Do it twice: baseline, then with the guide's Phone Master switches on.

### HIB-11 - Does an inbound network packet thaw Flash while the screen is off?
- Why: Hiber has a packet-based thaw (`reason:packet`) and a network watcher; per-app switches did not stop the freeze (HIB-10 pass 3). If a peer's packets thaw Flash, delivery works without keeping it running, and the daemon/keep-alive question changes.
- Setup: Infinix phone (debug build, probe optional) and the Windows app on the same Wi-Fi, connected as paired peers. Stream `adb logcat -v time > file` BEFORE the test (device buffer is only 256 KiB).
- Steps: phone screen off; from Windows send a chat message every 30 s for 3 min (note the times); screen on.
- Pass: each message arrives on the phone within ~2 s of sending, and `Hiber/sceneManager unfreeze uid: 10482 ... reason:packet` (or another reason) appears at each send. Fail: unfreeze lines only at screen-on (`LcdOn`/`appToTop`), messages arrive late at screen-on. Record which.
- **Result 2026-10-09 20:30-20:33, Infinix X6882B, desktop peer connected (TCP 192.168.0.156:52886 -> phone:45822): FAIL, and a root cause found.** Screen off 20:30:17; `freeze uid: 10482` at 20:30:22 and NO unfreeze until screen-on (20:33:39, `reason:appToTop`): no `reason:packet` thaw despite the peer's traffic. Cause: `TranNetworkManagementServiceMultiLinkImpl: linkTurb destorySocketByUid uid :10482` appears exactly 3.0 s after EVERY freeze of the UID (7 of 7 freezes in the captured logs, e.g. freeze 20:30:22.510 -> destroy 20:30:25.522): Transsion's network service destroys the frozen app's sockets. The session was already dead; at wake Flash logged `WS read loop ended remote=192.168.0.156:52886 (Software caused connection abort)` and redialed (`Broken pipe` while the PC side was gone). So a packet cannot thaw Flash: nothing is connected to deliver it to. Do not count on a live socket surviving screen-off on this firmware. Status: FAIL (2026-10-09).
- Consequence for design: while the phone screen is off the peer sees a disconnect ~3 s later; delivery must come from the durable outbox on reconnect (screen on / `LcdOn` / `appToTop`) or from a wake-up that works while frozen (FCM high-priority is the only candidate, option D, needs an ADR). Per-app switches, daemon process and wake lock cannot prevent it.
- Source: HIB-10 pass 3, ERROR-074, EXP-002.

### HIB-13 - Does traffic >= 10 KB/s plus the foreground notification keep Flash unfrozen at screen-off?
- Why: `TranImportantScene` protects an app whose measured speed is >= 10 KB/s AND which has a foreground service or ongoing notification (`docs/network/TRANSSION-HIBER-INTERNALS.md` 2.1). If true, an active file transfer survives screen-off on Transsion. Read from firmware, NOT yet measured.
- Setup: debug build on the Infinix, `adb logcat -v time > file` streaming first. `adb shell am start-foreground-service -n com.transfer.flash/.debug.DaemonProbeService --ez wakelock true --ei trafficKbps 50` (downloads from speed.cloudflare.com at ~50 KB/s; needs internet on the phone). Baseline: same without `trafficKbps`.
- Steps: screen off 3 min, screen on.
- Pass: no `Hiber/sceneManager freeze uid: <flash uid>` after screen-off (or `Hiber/importantScene` names traffic) and no `LATE BEAT` in `DAEMON_PROBE`. Fail: freeze 3-5 s after screen-off as in HIB-10. Then repeat with a real transfer between two devices.
- Source: HIB-10/11, internals doc.
- **Result 2026-10-09 20:52-20:55, Infinix X6882B, debug build, probe with wake lock + FGS, a 200 MB file pulled from the PC over LAN (`--ei trafficKbps 50 --es trafficUrl http://<pc>:8099/big.bin`; the default Cloudflare URL returned 404, so the first 40 s ran with no traffic): PASS.** Control (no traffic, screen on, no Flash activity open): `freeze uid: 10482 pids:[27408]` 4 s after start (20:52:50). With traffic (speed 37-59 KB/s): `Hiber/importantScene uid:10482 is Protected by traffic because of speed N KB/S` every 15-30 s, screen off 20:54:08 to 20:55:48 (100 s): no `freeze uid: 10482`, 118 consecutive beats at gapMs ~1003, zero `LATE BEAT`. So the firmware rule is real: a foreground service plus >= 10 KB/s keeps the UID unfrozen with the screen off. Not yet tested: the threshold (10 vs 5 KB/s), a real Flash transfer (HIB-13b: send a large file phone <-> desktop with the screen off and watch `traffic:` lines), whether the sockets survive the same way. Idle chat traffic (bytes/s) will NOT qualify.
- Status: PASS for the rule (probe traffic); HIB-13b TODO.

### HIB-12 - Does an active Bluetooth (GATT/BLE scan) connection list Flash in `bluetooth.active.applist`, and does that stop the freeze?
- **Setup:** Infinix X6882B, Android 14. Reverse-engineered `Bluetooth.apk`: `ProfileService.updateActiveAppName` writes `Settings.Global.putString(..., "bluetooth.active.applist", ...)`. Called on BLE scanning (`GattService.startScan`), advertising (`startAdvertisingSet`), and GATT client connect (`clientConnect`). Packages are never removed while the BT adapter stays on.
- **Result 2026-10-10: PASS.**
  - Started low-power BLE scan (`BluetoothLeScanner.startScan`).
  - `Settings.Global.getString("bluetooth.active.applist")` immediately contained `com.transfer.flash`.
  - Turned screen off for sustained deep sleep: Hiber logged `Hiber/importantScene: bt: packageName=com.transfer.flash` every 5 seconds!
  - `/sys/fs/cgroup/uid_10482/cgroup.freeze` remained strictly `0`. 38 consecutive heartbeats, 0 late beats (`gapMs ~1004`, `upGapMs ~1004`).
  - Sockets preserved. Zero audio focus, zero audio tracks, zero network traffic.
- **Status:** PASS (2026-10-10).

### HIB-03a - Transsion set-up guide opens the right screens
- Setup: same phone, release or debug build. Steps: Settings > Background transfers; the guide dialog should list the system exemption (hidden once granted) and four manual steps; tap Open on each that has a button.
- Pass: Open reaches the Phone Master power and auto-start screens, or falls back to Flash's app details page; record which class names resolved (`OEM_BATTERY` log) so the candidate list can be trimmed. Status: TODO

### HIB-15 — Does an isolated service with `android:useAppZygote="true"` keep Flash unfrozen without audio?
- **Setup:** Infinix X6882B (`X6882B-H8915STU-U-OP-250311V392`, Android 14, XOS 14.5.0) with Hiber active; `ZygoteShieldService` declared with `android:isolatedProcess="true"` and `android:useAppZygote="true"`; audio keep-alive completely disabled.
- **Result:**
  - `ProcessList.startProcess` calls `hookUpdateAppZygote(..., true)` immediately before the isolated process fork, triggering `Hiber/hiberManager: unfreeze: uid=10482, packageName=com.transfer.flash, reason=AppZygote.`
  - However, immediately after `ChildZygoteProcess.start(...)` returns, `ProcessList` calls `hookUpdateAppZygote(..., false)`, clearing `STATUS_APP_ZYGOTE`!
  - On sustained screen-off, `TranImportantScene.isImportantState` checks `STATUS_APP_ZYGOTE` which is false, and Hiber freezes the UID (`Hiber/sceneManager: freeze uid: 10482 com.transfer.flash pids:[25010, 23459]`).
- **Conclusion:** `AppZygote` provides transient unfreeze during process fork, NOT standing protection against screen-off hibernation. **Status:** FAILED / TRANSIENT ONLY (2026-10-09).

### HIB-16 — Home Screen AppWidget exemption (`STATUS_WIDGET`, Bit 6 = 64)
- **Setup:** Infinix X6882B running XOS 14.5; checked `dumpsys appwidget` and `Hiber/importantScene` logs.
- **Result:**
  - Decompilation of `TranImportantScene` confirmed Bit 6 (`IMPORT_WIDGET = 64`) is present in `IMPORT_SCREEN_ON_FLAG = 392191`, but **omitted** from `IMPORT_SCREEN_OFF_FLAG = 389052` (0x5EFBC).
  - An active widget keeps the app alive while the screen is on or dozing, but sustained deep screen-off (>20s) freezes both AliExpress and Flash unless accompanied by a screen-off shield.
- **Status:** SCREEN-ON ONLY / INSUFFICIENT FOR SCREEN-OFF (2026-10-10).

### HIB-17 — Floating Overlay Window exemption (`float_window`, Bit 2 = 4)
- **Setup:** Infinix X6882B, Android 14. Attached 1x1 transparent `TYPE_APPLICATION_OVERLAY` window via `WindowManager.addView` under `SYSTEM_ALERT_WINDOW` (isolated from Bluetooth and audio).
- **Result 2026-10-10:**
  - Screen ON: `TranAppStateManager.updateWindowState` intercepted `TYPE_APPLICATION_OVERLAY` (2038) and set `STATUS_SYSTEM_WINDOW`. Hiber logged `Hiber/importantScene: float_window: packageName=com.transfer.flash`.
  - Screen OFF: WindowManager cleared `isShown = false`. 5.6s after screen-off, `STATUS_SYSTEM_WINDOW` was removed, Hiber logged `Hiber/sceneManager: freeze uid: 10482 com.transfer.flash pids:[31550]` and placed the process in `/dev/freezer/frozen/tasks:31550`.
  - On waking the screen, the probe registered a 61,178 ms late beat gap (`LATE BEAT gapMs=61178: NOT SCHEDULED while CPU awake (frozen/throttled)`).
- **Status:** SCREEN-ON PASS / SCREEN-OFF FAIL (2026-10-10).




## 4zw. Enterprise hub: relay wire v2, bearer, enrolment proof (ADR-107..110, ERROR-170..174, 2026-10-12)

All of this is unit and contract tested (`:server:test` 83 tests incl. the real client transport against the real hub) and NOT device-verified.
Setup for every case: a hub built from this tree (`:server`), an organisation root (`Main` first-run), an enrolment invite, and the debug app on
a phone and/or the desktop app of the same build. Older builds cannot connect to this hub (wire v1 is gone).

### HUB-01 - A real phone completes the v2 relay handshake against a real hub
- **Setup:** hub reachable on the LAN over `http://` (no TLS yet, SEC-06); phone enrolled through an invite.
- **Steps:** start the hub with debug logging; open Flash on the phone; wait for the organisation tab to show connected; read the hub log and the phone log.
- **Pass:** hub log shows CHALLENGE sent, HELLO verified and WELCOME for the phone's device id within about 1 s; phone log shows the WELCOME principal with its role; no `ERR_*` frame; the device id is NOT in any URL in the hub's access log.
- **Source:** ERROR-170, ADR-109. **Status:** TODO

### HUB-02 - Message relay between two enrolled devices, sender is stamped
- **2026-11-22 retest:** The updated test Hub runs `2.3.0-beta.1`. The reported Windows sends were held by a pending sealing-key change and later reached the peer over LAN. After verifying the peer's code and confirming the new key in the Windows chat, send from Windows with LAN unavailable. Record the `chat.path` Hub route, receiving bubble and sender receipt. See ERROR-1045 and HUBH-02.
- **Setup:** two enrolled devices (phone + desktop) online at the hub.
- **Steps:** send a chat message from the phone to the desktop through the hub (LAN path off, or the hub-only route).
- **Pass:** the desktop shows the message from the phone's identity; the hub log's DELIVER names the phone's device id as `from`; the phone receives `DELIVERED`.
- **Source:** ERROR-170 (SEC-02). **Status:** TODO

### HUB-03 - Offline recipient is queued, then delivered after it reconnects
- **Steps:** switch the desktop off; send 3 messages from the phone; start the desktop.
- **Pass:** the phone saw `QUEUED` for each; the desktop receives all 3 in order after the handshake with `replay` set; the desktop log shows `FLASH_RECV_ACK` for each id. (Until Phase 2 the hub deletes rows on socket write: record whether any row was lost when the desktop is killed mid-drain, expect it may be, REL-02.)
- **Source:** ERROR-170, REL-02. **Status:** TODO

### HUB-04 - An expired or revoked device is refused with the right code
- **Setup:** enrol a device, then (a) set the phone clock 8 days ahead, (b) separately add its serial to a revocation list (needs Phase 2 for a served list; until then use the unit-level `RevocationList` through a debug hub build).
- **Pass:** (a) the hub answers `ERR_EXPIRED` and the app shows the organisation as "needs renewal / re-enrol", not a retry loop; (b) `ERR_REVOKED` and the client stops reconnecting (state REVOKED).
- **Source:** ERROR-173, ADR-110. **Status:** TODO (revoked case BLOCKED on Phase 2)

### HUB-05 - A client pinned to organisation A refuses hub B
- **Steps:** enrol with hub A, then point the app at hub B (different root) by editing the stored hub URL.
- **Pass:** the client never sends a HELLO to B (hub B log shows a CHALLENGE and then a client close/timeout); the client log says the serverId does not match the pinned realm. A v1 (older) build against the new hub fails to connect and the hub logs `ERR_HANDSHAKE_TIMEOUT`.
- **Source:** ERROR-170, ADR-109. **Status:** TODO

### HUB-06 - Directory browse over the bearer
- **Steps:** from the enrolled phone open Browse organisation groups; watch the hub log.
- **Pass:** one `/api/v1/auth/challenge` + `/api/v1/auth/verify`, then directory calls with `Authorization: Bearer`; groups visible are those of the phone's own department; a request with a forged `X-Device-Id` of another device and no bearer is not used when a bearer is present (check with `curl`).
- **Source:** ERROR-171, SEC-14. **Status:** TODO (the app wiring of the bearer is a Phase 3 item; until then run the `curl` half only)

### HUB-07 - Enrol through a QR/`flash://enroll` link with proof of possession
- **Steps:** generate an invite in the admin UI; scan it with the phone (and paste it on the desktop); complete enrolment.
- **Pass:** the hub log shows one `ENROLLED` with a certificate window of 7 days or shorter than the delegation; an invite with `root=` removed is refused by the app with a clear message; a second use of a single-use token fails and does not burn a different token.
- **Source:** ERROR-174, SEC-07 (part). **Status:** TODO

### HUB-08 - Certificate lifetime clamp
- **Steps:** start the hub with a delegation window shorter than 7 days (debug option) and enrol.
- **Pass:** the issued certificate's `validTo` equals the delegation's `validTo` and `validFrom` is not before the delegation's.
- **Source:** ERROR-173, SEC-18. **Status:** TODO

### HUB-09 - Directory shapes: counts and approval state show in the app
- **Steps:** with a group that needs approval and one with 3 members, open the browse sheet on phone and desktop.
- **Pass:** the approval-required state and the correct member counts and display names are shown (the old build showed 0 and no approval state).
- **Source:** ERROR-174, CLI-03. **Status:** TODO

### HUB-10 - Non-ASCII payload through the relay
- **Steps:** send messages with emoji, CJK text and a 60 KiB text body through the hub between two devices.
- **Pass:** identical text on arrival; the 60 KiB message arrives whole, a message above 64 KiB is refused by the sender with a sentence, not a crash.
- **Source:** ERROR-172, REL-12, CLI-11. **Status:** TODO

### HUB-11 - Silent socket is cut at the handshake deadline
- **Steps:** `nc <hub> 8443` style raw WebSocket upgrade (or `websocat`) and send nothing.
- **Pass:** the hub sends a CHALLENGE, then `ERR_HANDSHAKE_TIMEOUT` with a fixed sentence at about 10 s and closes; the hub log shows no stack trace and no exception text on the wire.
- **Source:** ERROR-170, SEC-16 (part). **Status:** TODO

### HUB-12 - Sustained background connection survives a bearer and certificate boundary
- **Steps:** leave the enrolled phone connected for 20 minutes screen on, then 20 minutes screen off.
- **Pass:** the session stays up (or reconnects within backoff and re-handshakes cleanly); no `ERR_AUTH`/`ERR_EXPIRED` appears in either log. Record the device (Transsion handsets freeze, HIB-10).
- **Source:** ADR-109. **Status:** TODO

### HUB-13 - A hub-routed 1:1 chat shows the colleague Online (relayed), and its typing indicator
- **Setup:** two devices enrolled in the same hub with invites that leave them **without a department** (the owner's case, ERROR-741), on **different networks** (or with the LAN path impossible for them: different Wi-Fi, one on mobile data).
- **Steps:** open the 1:1 chat from the Hub tab (or People), watch the header and the list, then type in the other device's composer. Optionally also open the Hub tab and check the people list.
- **Pass:** the header reads **Online** and the link banner reads **Relayed** (`FlashNetworkTransport.Relay`), not "Offline"/"Searching for devices…"; the list row is Online; the typing indicator appears within a second or two; the Hub tab shows the colleague as **HUB**, not OFFLINE. Logs: one `/api/v1/directory/people` request about every 15 s per device (no `429`). Closing the other app turns it Offline within about one poll interval (≤ ~20 s); an offline hub does **not** flip everybody to Offline (the last answer is kept).
- **Source:** ERROR-741, ADR-139. **Status:** TODO

### HUB-14 - A presence-hidden colleague claims nothing, and an old hub degrades safely
- **Setup:** a hub with directory privacy on (`presenceVisible` false for the colleague's department, or hidden department), plus a hub build without `/directory/people` (or its 404 forced).
- **Steps:** open the chat with that colleague, and open the Hub tab, on a build with the fix.
- **Pass:** the client never invents Online for the hidden colleague (no flashing between Online and Offline every poll), and with a hub that answers `404` on `/directory/people` the chat simply keeps its previous state with no crash and no repeated error toast; the Hub tab does not mass-flip everyone to OFFLINE.
- **Source:** ERROR-741, ADR-139. **Status:** TODO


## 4zx. Enterprise hub relay: delivery, mailbox, limits, operations (ADR-112, ERROR-230..237, 2026-10-12)

All of these are owed: the code is unit and contract tested (real sockets in-JVM) but never run against real handsets, a real network cut, or
real load. Numbers measured in the JVM (no sockets): 200 devices x 50 messages with random disconnects, 10,000 messages, all delivered at least
once, mailbox empty, 3.1 s idle machine (9.5 s while three Gradle builds ran); that is the only load figure so far.

### HUBB-01 - 500 simulated sessions
- **Setup:** hub on the target machine (the real VPS or laptop), a load script (or `RelayLoadTest` with `FLASH_LOAD_DEVICES=500 FLASH_LOAD_MESSAGES=100` (environment) against real sockets via 500 `KtorRelayTransport` clients).
- **Pass:** every message delivered at least once, `/metrics` `flash_mailbox_queued_rows` returns to 0, hub RSS and CPU recorded, `flash_relay_sessions` = 500 during the run, no `ERR_RATE_LIMIT` for well-behaved clients. Record p99 of `flash_relay_ack_latency_seconds` if exposed.
- **Source:** ADR-112, REL-04/05. **Status:** TODO (measurement, backlog section 5 rule)

### HUBB-02 - 100,000 queued rows
- **Steps:** with `MailboxLimits` raised for the test, queue 100k small rows for one offline device, connect it, acknowledge everything.
- **Pass:** drain completes in pages of 100 without the hub's heap growing with the queue (watch `/metrics` memory), the socket never stalls other sessions (a second pair keeps chatting with latency noted), the table is empty afterwards and `PRAGMA freelist_count` returns to near 0 after the next sweeper run (incremental vacuum).
- **Source:** REL-02/07/11. **Status:** TODO

### HUBB-03 - `kill -9` during a drain
- **Steps:** queue 500 rows, connect the recipient, kill the hub process mid-drain, restart it, reconnect.
- **Pass:** all 500 arrive (some twice with `replay=true`, deduplicated by the client), none lost; `PRAGMA integrity_check` is `ok`; the WAL is recovered.
- **Source:** REL-02, REL-15. **Status:** TODO

### HUBB-04 - Half-open socket by a real network cut
- **Steps:** phone on Wi-Fi sends to a second device; cut the phone's route without closing the socket (airplane mode off-on is not enough: pull the router uplink or use a firewall DROP rule), send 10 messages to the phone from the other device, restore.
- **Pass:** the hub closes the dead session on the pong timeout (<= 45 s), the 10 messages arrive after the phone reconnects, the senders see `DELIVERED` only when the phone acknowledged (`QUEUE_STATE DELIVERED` after the reconnect).
- **Source:** REL-02, REL-05. **Status:** TODO

### HUBB-05 - Transsion / Hiber reconnect (HIB-10 family)
- **Steps:** Infinix handset enrolled, screen off 30 minutes with 20 messages sent to it from another device, screen on.
- **Pass:** all 20 arrive, none lost, no duplicate shown to the user (client dedupe), hub log shows the session ending and a fresh handshake, `superseded` kick if the old socket had not died yet. Record device and build.
- **Source:** REL-01/02, HIB-10. **Status:** TODO

### HUBB-06 - Reconnect race on a real network switch
- **Steps:** a phone switches Wi-Fi to mobile data and back five times in a minute while a second device sends every 2 s.
- **Pass:** the phone is registered after each switch (hub `flash_relay_sessions` correct), no message lost, no session left dead after the last switch.
- **Source:** ERROR-230, REL-01. **Status:** TODO

### HUBB-07 - Revoke a connected device
- **Steps:** revoke an online enrolled device from the admin console.
- **Pass:** the device is disconnected within a second (client state REVOKED, no reconnect loop); a device revoked while offline is refused at the next handshake with `ERR_REVOKED`.
- **Source:** ERROR-232, SEC-02/05. **Status:** TODO on a device (2026-10-13: the revoke wiring exists in `HubServices`; the real-client path, kick within the bound, REVOKED status, dead bearer and re-enrol is automated in `E2eLifecycleContractTest`; the phone-in-hand version is HUBE-04)

### HUBB-08 - Group fan-out in a real department group
- **Steps:** a group of 6 devices (2 offline); one member sends; a non-member tries to send to the group id.
- **Pass:** 4 receive at once with `group` set, the 2 offline get it on reconnect, the sender sees one aggregate ACK `delivered=4 queued=2`; the non-member gets `REJECTED / ERR_NOT_MEMBER`. NOTE: the CLIENT app must consume `Send.group` first (not wired on 2026-10-12).
- **Source:** ERROR-236, REL-14. **Status:** TODO (blocked on the client wiring; the server side with 4 members, one offline and a non-member is automated in `E2eGroupAndLimitsContractTest.aGroupMessageReachesLiveMembers...`: aggregate ACK `delivered=1 queued=1 failed=0`, replay carries `group`, non-member and unknown group both `ERR_NOT_MEMBER`)

### HUBB-09 - Mailbox expiry notice
- **Steps:** set `FLASH_MAILBOX_TTL_DAYS=1` (needs the `Main.kt` wiring), queue a message to an offline device, wait 25 hours or advance the hub clock in a debug build.
- **Pass:** the row is gone, the online sender receives `QUEUE_STATE EXPIRED` and shows it, `/metrics` shows `flash_mailbox_expired_total` 1.
- **Source:** REL-09/11. **Status:** TODO (2026-10-13: `HubServices` does wire `mailboxTtlDays` and the stored lifetime is checked in `E2eRelayContractTest.theMailboxLifetimeFollowsTheHubClock...`; the expiry sweep and `QUEUE_STATE EXPIRED` on a device are still owed)

### HUBB-10 - Oversized and fragmented frames
- **Steps:** with `websocat`, send a 300 KiB text frame, then a 300 KiB message split into 1 KiB fragments; watch hub memory.
- **Pass:** the first closes the connection; for the second record whether the hub buffers the whole message before refusing it (known residual risk, ADR-112). If memory grows with the fragment count, open an ERROR and cap fragments.
- **Source:** REL-04. **Status:** TODO

### HUBB-11 - Management endpoints behind a reverse proxy
- **Steps:** hub behind nginx/Caddy; call `/health`, `/health/detail`, `/metrics` from outside and from the proxy host.
- **Pass:** `/health` answers `{"status":"ok"}` only; `/health/detail` and `/metrics` answer 403 without the management bearer token even from the proxy host (proxy headers are present); with the token they answer 200; per-IP connection limit counts real client addresses only if `trustForwardedFor` is set and the proxy is trusted.
- **Source:** SEC-16, REL-13. **Status:** TODO

### HUBB-12 - Graceful shutdown with live sessions
- **Steps:** 20 devices connected, 5 messages unacknowledged, `docker stop` / SIGTERM the hub.
- **Pass:** the hub exits within 10 s; every client got `FLASH_KICK server_shutdown` and reconnects after the restart; the 5 messages arrive after the restart; the database file has no `-wal` leftover.
- **Source:** REL-13. **Status:** TODO

## 4zy. Enterprise hub identity, revocation, TLS, admin (ADR-111, ADR-113..115, ERROR-200..212, 2026-10-13)

Phase 2 SERVER-A. All of it is unit- and contract-tested (`:server:test`), none of it has run against a phone, a real authenticator app, a TLS proxy or Docker.
Commands use `server` for the installed hub launcher (`server/build/install/server/bin/server`) or `java -jar`.

### HUBA-01 - Offline root, keytool, delegation, first enrolment
- **Setup:** an offline machine (or a separate directory) with the hub's installDist, and a clean hub data directory.
- **Steps:** (1) `server keytool init-root --out ./root` (give a pass-phrase). (2) Start the hub with an empty data dir; read the log (awaiting-delegation banner prints the delegate public key). (3) `server keytool issue-delegation --root-key ./root/root-identity.pk8 --server-pub <data>/server-identity.pub --scopes enrol:member,revoke:member --out delegation.cert`. (4) Copy `delegation.cert` to `<data>/delegation.cert` and restart the hub. (5) Enrol a phone from an invite.
- **Pass:** `ls -l` shows `root-identity.pk8` mode 0600 (owner-only ACL on Windows) and it is encrypted (no `BEGIN` or base64 PKCS8); the hub data dir never contains `root-identity.pk8`; the hub starts only after step 4 enrols; the phone enrols and `/health/detail` shows `delegationDaysRemaining`. Copying the root key into the data dir makes the hub refuse to start with a message naming it.
- **Source:** ERROR-200, ADR-111, SEC-04. **Status:** TODO

### HUBA-02 - Awaiting-delegation mode and hot reload of a replacement
- **Steps:** start a hub with no delegation; open the admin console and `/health`; try to enrol and to open the relay; then install a first delegation and restart; later issue a second delegation with a higher serial and drop it into the data dir (or `POST /admin/api/v1/delegation/reload` with step-up).
- **Pass:** enrol answers 404 and the relay refuses while awaiting; the log says to restart after the first delegation; the replacement is picked up within 60 s without a restart and an enrolled device keeps working; a delegation with the same or a lower serial, signed by another root, or for another hub key is refused and the log names why.
- **Source:** ERROR-200, ADR-111. **Status:** TODO

### HUBA-03 - Delegation expiry warnings and expiry
- **Steps:** issue a delegation with `--valid-days 15`, then (clock or a 2-day delegation) wait for 14 and 3 days left; separately let one expire.
- **Pass:** a WARN line at 14 days and another at 3 days left (and the console overview shows the days left); after expiry enrolment and renewal are refused with a sentence, existing relay sessions are not silently extended, and the hub does NOT re-issue a delegation itself.
- **Source:** ERROR-200, SEC-04. **Status:** TODO

### HUBA-04 - Real invites, duplicate ids, revocation of an invite
- **Steps:** create an invite in the console (and a bulk of 5); enrol phone A; try to enrol phone B with the same invite; revoke an unused invite and open it; try to enrol under phone A's device id again; over `http://` try an invite while the hub is in strict mode.
- **Pass:** each single-use invite works once; the second use and the revoked invite are refused with a clear sentence and the invite list shows USED / REVOKED; re-enrolling an existing id is refused WITHOUT burning the invite; the hub refuses to create a plain-http invite unless `--allow-insecure`; the QR from the console scans.
- **Source:** ERROR-202, ERROR-211, SEC-07, REL-16. **Status:** TODO

### HUBA-05 - Restart persistence
- **Steps:** enrol 2 devices, create an admin, a department and a group, then `kill -9` the hub and start it again.
- **Pass:** the next enrolled device gets a serial larger than every earlier one; the quota is not reset; `/admin/setup` stays closed; the admin can log in with the same password and authenticator; the directory still has the department, group and members; an unused invite still works once; `GET /api/v1/revocations` version did not go back.
- **Source:** ERROR-203, ERROR-204, SEC-08, REL-10. **Status:** TODO

### HUBA-06 - Directory over the bearer, scoped by the enrolled department
- **Steps:** with `curl`, call `/api/v1/directory/me` and the groups routes without a bearer, with a bearer of device A while sending a forged `X-Device-Id` of B, and with a bearer of a device in another department.
- **Pass:** 401 without a bearer; the principal is always the bearer's device (the forged header is ignored); the other department's groups are not listed and a hidden group answers like a missing one; `department=*` lists nothing extra; joining a group needing approval creates a request that an admin approves in the console.
- **Source:** ERROR-204, SEC-03. **Status:** TODO

### HUBA-07 - Revoke a connected phone from the console
- **Steps:** phone connected to the relay, in a group, with a live bearer; revoke it from the admin API (needs the step-up confirmation, see HUBA-12 for the scripted flow); then try to reconnect and to call the directory; then unrevoke.
- **Pass:** the live socket is closed with `FLASH_REVOKED` within one frame; the bearer stops working at once (401/403 `ERR_REVOKED`); the phone leaves the directory; reconnect with the old certificate is refused after unrevoke too (the old serial stays revoked), a fresh invite re-enrols the same id; the audit log has `device.revoke` and `device.unrevoke` with actor and reason.
- **Source:** ERROR-201, ADR-113, SEC-05. **Status:** TODO

### HUBA-08 - TLS `self` mode with a phone
- **Steps:** run with `--tls-mode=self` and an https external URL; read the logged certificate fingerprint; enrol a phone that pins it; restart the hub; later fake the clock to within 30 days of expiry.
- **Pass:** the certificate (and its fingerprint) is identical after a restart, `tls/` files are owner-only, the phone connects over wss and https; a new certificate is generated only inside the 30-day window and the log says the clients must re-pin; the console cookie is `__Host-flash_admin_session` with Secure, HttpOnly, SameSite=Strict.
- **Source:** ERROR-205, ADR-114, SEC-06. **Status:** TODO

### HUBA-09 - Behind a reverse proxy: forwarded headers, rate limits, management listener
- **Steps:** nginx/Caddy in front with `FLASH_TRUSTED_PROXIES=<proxy ip>`; hammer `/api/v1/auth/challenge` and the enrol endpoint from one IP and from two; send a forged `X-Forwarded-For` straight to the hub port; reach the console only via `ssh -L 8444:127.0.0.1:8444`; call `/metrics` with and without `FLASH_MANAGEMENT_TOKEN`.
- **Pass:** the limiter throttles per real client address (429 `ERR_RATE_LIMIT`), a forged header from a non-proxy peer changes nothing; `/admin` answers 404 on the public port and works on 8444; `/metrics` and `/health/detail` are 403 through the proxy without the token and 200 with `Authorization: Bearer <token>`.
- **Source:** ERROR-205, ERROR-207, ADR-114. **Status:** TODO

### HUBA-10 - Docker image
- **Steps:** `docker build -f server/Dockerfile -t flash-hub:local .` from the repo root; inspect the build context and layers for `keystore.properties`, `*.jks`, `.git`, `tools/.tavily_api_key`; `docker run` with a volume; `docker inspect --format '{{.State.Health.Status}}'`.
- **Pass:** none of those files is in any layer; the process runs as uid 10001 (`docker exec ... id`); `/data` is the only writable path; the container becomes `healthy` within 60 s, and `unhealthy` when the hub process is stopped inside; only 8443 is EXPOSEd. (The image has not been built by the author: record any Gradle or base-image problem as a new ERROR.)
- **Source:** ERROR-206, ADR-114, SEC-16. **Status:** TODO

### HUBA-11 - Admin login with a real authenticator
- **Steps:** complete `/admin/setup` with the setup token from `<data>/setup-token.txt` (not on the console); log in with an authenticator app; reuse the same code twice; fail the password 5 times in a burst from two tabs; use a recovery code; run `server admin-recovery --username <name>` on the host.
- **Pass:** the setup token is not printed in the container log (only its path); a code is refused the second time within its window; the lockout counts the burst exactly (no extra attempts through the race); a recovery code works once; admin-recovery prints a new password, ends the admin's sessions and writes `ADMIN_BREAK_GLASS` to the audit log; passwords hash with 600k PBKDF2 (the DB row starts with the versioned prefix).
- **Source:** ERROR-208, ADR-115, SEC-10. **Status:** TODO

### HUBA-12 - Step-up confirmation from the admin's enrolled device
- **Steps:** needs the client or admin-UI phase that signs `HubStepUp.proofBytes`. Until then replay the flow with a script that holds the device key: `POST /admin/api/v1/stepup/challenge`, sign, `POST /stepup/verify`, then call revoke with `X-Step-Up`.
- **Pass:** revoke, unrevoke, revoke-by-serial, delegation install/reload, create/reset/disable admin, settings change and a non-member invite all answer 403 `ERR_STEP_UP` without a confirmation; a confirmation is accepted once only, for its own action and target, and expires after 5 minutes; a signature from any other key (or from a revoked device) confirms nothing.
- **Source:** ERROR-209, ADR-115, SEC-12. **Status:** BLOCKED (client/UI phase). 2026-10-13 UPDATE: the console now has a browser signer (ADR-125, ERROR-340); the real-browser flow signed and revoked serial 4242 (P1363 accepted). A PHONE as signer is not built: see HUBU-11. Re-test with the console in HUBU-09 and HUBU-05.

### HUBA-13 - Audit chain survives a restart and detects tampering
- **Steps:** perform 10 admin actions, restart, `GET /admin/api/v1/audit/verify`, export the CSV, then edit one row in `flash-hub.db` with `sqlite3` and verify again.
- **Pass:** verify reports OK with the same head hash after the restart; after the manual edit (and after deleting a middle row) it reports the first broken index; the export contains actor, action and details for logins, setup attempts, enrolments, revocations and delegation loads.
- **Source:** ERROR-210, SEC-13. **Status:** TODO

### HUBA-14 - A phone fetches and honours the signed revocation list
- **Steps:** revoke device B; on device A (client phase) fetch `GET /api/v1/revocations` with its bearer; try to open a chat with B; install a root-signed list with a higher version from the offline machine.
- **Pass:** the list verifies against the pinned root or the hub's `revoke:member` delegation, its version only grows, A refuses B's certificate, and a list that is older or signed by a delegate lacking `revoke:member` is refused.
- **Source:** ERROR-201, ADR-110, ADR-113. **Status:** BLOCKED (client phase consumes the list)

## 4zz. Enterprise hub, phone and desktop client (ADR-120..123, ERROR-260..270, 2026-10-13)

Phase 2 CLIENT. All of it is unit-tested (`:core:network`, `:core:security`, `:core:messaging`, `:ui:chat`); none of it has run against a real hub on a phone. Needs a hub from section 4zy (HUBA-01..) with a delegation, one invite, and two enrolled devices (a phone and the desktop, or two phones). The Compose rendering of the new Settings card and sheets has no automated test. Logs to read: tag `HUB`.

### HUBC-01 - Enrol over wss, Settings card shows the live state
- **Steps:** (1) Settings -> organisation: paste a link whose root pin is missing (an old link): the Join button stays off. (2) Paste a link with a pin for an `https` hub: join. (3) Watch the card; open the detail sheet (tap or long-press). (4) Paste a link for a hub with the wrong root; paste a plain `http://` hub address.
- **Pass:** (2) card shows a green dot and "Connected to <hub>", the detail lines name the hub, the certificate end date and the organisation key; (4) both are refused with a plain sentence and nothing is stored (Settings still says "not part of an organisation"); no log line contains a token, a key or a full link.
- **Source:** ERROR-260, ERROR-268, ADR-120, CLI-01. **Status:** TODO

### HUBC-02 - Leave the organisation, offline leave, restore groups
- **Steps:** (1) Leave while online; check the hub's device list. (2) Re-enrol; "Restore N groups" is offered; tap it. (3) Leave with the hub stopped; start the hub later.
- **Pass:** (1) the hub no longer lists the device and Settings says so in plain words; (2) the previously joined groups reappear without a new approval; (3) the sentence says the hub could not be told, and the hub receives the unenrol once reachable (device disappears from its list within a few minutes). Pending "Waiting for approval" rows are gone after leaving.
- **Source:** ERROR-267, ADR-120, CLI-09. **Status:** TODO

### HUBC-03 - Hub restart, reconnect spread, revocation, renewal, slow collector
- **Steps:** (1) With 2 devices online stop the hub, start it 30 s later; read the reconnect timestamps. (2) Revoke device A in the console; watch A. (3) Put A in airplane mode until its certificate is inside the renewal window (shorten the delegation lifetime for the test), then reconnect. (4) Receive a burst of 200 messages while the app is busy (open the debug log screen, scroll).
- **Pass:** (1) retries are spread (not the same second on two devices) and capped, the status line says "Trying again in ..."; (2) A shows the revoked banner with Re-enrol only after the root-signed list names it, and does not retry meanwhile; (3) a new certificate (new serial) is installed without a user action; (4) the socket is not closed by the hub for a missed pong (no `1011` close in the hub log) and no message is lost (`KtorRelayTransport` pong behaviour is NOT unit-tested).
- **Source:** ERROR-261, ADR-120, CLI-07, CLI-08, CLI-13. **Status:** TODO

### HUBC-04 - LAN first with a 2 s grace, hub-only delivery, hub-held message
- **Steps:** (1) A and B on the same Wi-Fi: send; check the logs. (2) Put B out of LAN reach but online to the hub: send. (3) Switch B off, send three messages from A, wait 40 minutes, switch B on. (4) Fill the hub mailbox quota (server setting) and send.
- **Pass:** (1) the message goes over LAN only (no `HUB send` line unless the receipt is missing for 2 s); (2) it arrives through the hub with one tick; (3) A shows the messages as sent (not Failed) past 30 minutes and B gets all three once, in order; (4) the message becomes Failed with a friendly sentence (wording in `TransferFailureText` / hub notes), not an exception text.
- **Source:** ERROR-263, ADR-122, CLI-06. **Status:** TODO

### HUBC-05 - Sealed content once the hub publishes sealing keys
- **Setup:** BLOCKED until the hub implements `PUT /api/v1/device/sealing-key` and returns `sealingPublicKey` / `sealingSignature` on directory members. Until then verify only the negative: with "Messages through the hub" OFF and no sealing key, a hub-only send is not sent as plaintext (it stays waiting or fails with a plain sentence; record which).
- **Steps:** turn the setting on (disclosure dialog must appear first), send hub-only, capture the hub's mailbox row.
- **Pass:** the stored payload starts with `SEALED_V1.`, contains no readable text, and the recipient shows the message; with the setting off on the recipient the sealed message is still opened (setting only governs plaintext).
- **Source:** ERROR-264, ADR-121, ADR-124, CLI-05. **Status:** UNBLOCKED IN CODE 2026-10-13 (ADR-126): both hosts now generate, protect and publish a key and build a `HubSealingPort`; unit-tested, tested against the real hub in `E2eHostSealingLifecycleTest`, NOT device-verified: run HUBH-01 (and HUBE-05). History: was BLOCKED on the HOSTS, not on the hub (2026-10-13): the hub now serves sealing keys and the whole path (publish, verify binding, serve, seal, mailbox holds no plaintext, open) is automated in `E2eSealedMessageContractTest` / `E2eSealingKeyContractTest`; what is missing is a host that generates a key pair, publishes it (`publishSealingKey`) and builds a `HubSealingPort`. Device test is HUBE-05.

### HUBC-06 - A sealed message that was changed or re-sent is refused
- **Steps:** with HUBC-05 working, edit one byte of the mailbox row, and separately replay the same row under another sender id (needs a modified hub build).
- **Pass:** the recipient shows nothing, logs a `HUB` line saying it was refused, and still acknowledges so the hub does not replay it for ever.
- **Source:** ERROR-264, ADR-121, ADR-124. **Status:** UNBLOCKED IN CODE 2026-10-13 (ADR-126; the recipient counts a refused message in "Messages not opened", see HUBH-05); NOT device-verified. History: BLOCKED on the HOSTS (see HUBC-05); the byte-flip, re-id and impersonation refusals are automated in `E2eSealedMessageContractTest.aPayloadChangedInTransit...` and `aMaliciousEnrolledDevice...`. Device test is HUBE-05.

### HUBC-07 - Acknowledge only after the message is stored (kill the app mid-delivery)
- **Steps:** A sends 20 messages to B through the hub while B is online to the hub only; force-stop B during the burst; start B again.
- **Pass:** after the restart B shows every message exactly once (no gap, no duplicate), the hub's queue for B is empty afterwards; the log shows `RECV_ACK` lines only after the matching `stored` lines.
- **Source:** ERROR-262, ADR-122, CLI-14, CLI-15. **Status:** TODO

### HUBC-08 - Screen-off redelivery on a Transsion / Samsung phone
- **Steps:** enrol the phone, lock the screen for 20 minutes, have a colleague send three messages through the hub, unlock.
- **Pass:** the messages arrive once on unlock or by the 15 minute wake-up (record which); no duplicates; the status card says "Offline" while frozen and returns to "Connected" without a manual step. Compare with HIB-* results before blaming the hub.
- **Source:** ERROR-261, ADR-041, `docs/` Transsion research. **Status:** TODO

### HUBC-09 - Join a group that needs approval
- **Steps:** an admin makes a department group "approval required"; on a member phone open Browse groups and tap Join.
- **Pass:** the button says "Waiting for approval", the chat list shows a "Waiting for approval" row at the top (no empty chat), the row disappears and the group opens within 60 s of the approval; a refusal shows a plain "declined" sentence and the row goes away.
- **Source:** ERROR-265, ADR-123, CLI-04. **Status:** TODO

### HUBC-10 - Admin approves and declines inside Flash
- **Steps:** with two pending requests, the group admin opens Browse groups -> the group row -> requests.
- **Pass:** both are listed with the applicant's name, Approve joins that person, Decline refuses; a non-admin never sees the panel; a failure (hub stopped) shows a plain sentence and keeps the row.
- **Source:** ERROR-265, ADR-123. **Status:** TODO

### HUBC-11 - Members who are not paired with each other (known limitation)
- **Steps:** three people join one department group; A and B are paired, C is known to both only through the organisation; send from A and from C.
- **Pass (documents the limit, ERROR-266 stays OPEN):** the Browse groups sheet shows the sentence "Group messages reach colleagues you are paired with ..." and the behaviour matches it (C does not read A's messages). A change of this result means someone changed group trust: read ADR-123 first.
- **Source:** ERROR-266, ADR-123, CLI-16. **Status:** TODO

## 4zzz. Real phone + real hub: the client/server contract on a device (ADR-124, ERROR-330..337, 2026-10-13)

The automated contract tests (`server/src/test/kotlin/com/transfer/flash/server/e2e/`, about 40 tests) run the real client classes against the real hub on loopback with a shared test clock. They prove the two sides agree on the wire. They do not prove a phone on a Wi-Fi network behaves; these do.

### HUBE-01 - Enrol on a phone, one connection, no kick loop
- **Setup:** a hub with a delegation (HUBA-01), a phone on the same Wi-Fi, an invite link.
- **Steps:** open the link, enrol, wait 60 s, then read the hub's `/health/detail` (connection count) and the phone's Hub log.
- **Pass:** exactly one session for the phone; no `superseded` / `FLASH_KICK` lines in either log; Settings shows Online and stays Online. (ERROR-333: before the fix two loops fought for ever.)
- **Source:** ERROR-333, CON-04. **Status:** TODO

### HUBE-02 - Invite refusals and join workflow read correctly on the phone
- **Steps:** (a) open an expired invite, (b) open a used invite, (c) fill the device quota and enrol one more, (d) ask to join an approval group, have an admin decline it in Flash, wait for the next 60 s poll.
- **Pass:** (a) the sentence says the invite expired, (b) it says the invite was used, (c) it says the organisation is full, (d) the phone shows the request was declined once and offers to ask again; it does not keep saying "waiting".
- **Source:** ERROR-330/331/332. **Status:** TODO

### HUBE-03 - Send to a colleague who is offline, then bring them back
- **Steps:** phone B off Wi-Fi; phone A sends 3 messages through the hub; B comes back.
- **Pass:** A shows the messages as held by the hub (not failed), B receives them oldest first once, A shows delivered after B's receipt; the hub mailbox is empty afterwards (`flash_mailbox_*` metrics).
- **Source:** ERROR-334, CON-05. **Status:** TODO

### HUBE-04 - Revoke from the console and watch the phone
- **Steps:** with a connected phone, revoke it from the admin console (step-up); note the time; watch the phone.
- **Pass:** within about 10 s the phone shows the "removed from the organisation" notice, its Hub credentials are gone, the hub shows it offline; after an admin lifts the revocation the same install enrols again with a new invite. Record the seconds from revoke to notice.
- **Source:** ERROR-335/336, CON-06. **Status:** TODO

### HUBE-05 - Sealed message between two phones (needs a host that publishes keys)
- **Setup:** UNBLOCKED IN CODE 2026-10-13 (ADR-126): both hosts publish their own key after enrolment; use HUBH-01 and HUBH-02 for the steps of a build with host sealing. (Was: BLOCKED until a host publishes a sealing key.)
- **Steps:** both phones publish, A sends a sealed message to an offline B, read the hub's mailbox row, B comes back, flip one byte of a second stored row.
- **Pass:** the row holds no readable text; B shows the first message; the tampered one is refused with a `HUB` log line.
- **Source:** ADR-124, ADR-126, CLI-05. **Status:** TODO (was BLOCKED on host work; host work built 2026-10-13, see HUBH-01)

### HUBE-06 - Hub restart with phones connected
- **Steps:** stop the hub for 30 s with two phones online and one message held for an offline third, start it again.
- **Pass:** both phones are Online again within about 40 s without opening the app, reconnects are spread (no simultaneous burst in the hub log), the held message arrives when the third phone returns, no phone has to re-enrol.
- **Source:** E2eRestartContractTest, HUBC-03. **Status:** TODO

### HUBE-07 - Certificate renewal window on a phone
- **Steps:** with a hub whose device certificates live 7 days, move the PHONE's date forward to inside the last 24 hours (or wait 6 days); keep it online.
- **Pass:** the phone renews by itself (new serial in Settings -> Connection details), the relay reconnects once on the new certificate, messages still flow; with the date moved more than 72 hours past the end the phone shows "certificate expired" and a fresh invite re-enrols it.
- **Source:** E2eLifecycleContractTest, SEC-18. **Status:** TODO

### HUBE-08 - Unenrol while the hub is unreachable, then reachable
- **Steps:** turn the hub off, leave the organisation on the phone, turn the hub on, wait for the phone's maintenance round.
- **Pass:** the phone leaves at once (credentials cleared), the hub removes its directory entry once told, a second "tell the hub" attempt is treated as done and nothing is retried for ever.
- **Source:** CON-08, HUBC-02. **Status:** TODO



## 4zzzz. Hub admin console (UI agent, 2026-10-13, ADR-125, `docs/ui/hub-admin-console.md`)

Built and checked in headless Edge on localhost only (see section 14 of the design doc). Everything below is owed. Record results in the Results log.

### HUBU-01 - Browser matrix
- **Steps:** open `/admin/` on a hub in Chrome, Edge, Firefox and Safari (desktop) and Chrome on Android / Safari on iOS; sign in, visit every page.
- **Pass:** no console errors, no layout break, no horizontal scroll at 390 and 1440 px, the step-up key can be registered and used (Safari: IndexedDB `CryptoKey` storage works in a normal window).
- **Source:** ADR-125. **Status:** TODO

### HUBU-02 - Keyboard-only and screen reader
- **Steps:** use only the keyboard (Tab, Shift+Tab, Enter, Space, Esc, `?` for shortcuts) through sign-in, a device revoke and an invite creation; repeat with NVDA on Windows (and VoiceOver on macOS).
- **Pass:** every control reachable and visible when focused, dialogs trap and restore focus, table sort state and row selection are announced, toasts are announced politely, the session-expiry warning is announced.
- **Source:** design doc sections 8 and 9. **Status:** TODO

### HUBU-03 - Zoom, text size and print
- **Steps:** 200% browser zoom and 200% text size at 1440 and 390 px; print an invite card.
- **Pass:** no clipped text or overlapping controls; the printed card shows the QR, the organisation name and the steps, and no navigation.
- **Source:** design doc section 9. **Status:** TODO

### HUBU-04 - Air-gapped load
- **Steps:** hub on a machine with no route to the internet; browser devtools Network tab while loading every page.
- **Pass:** every request is same-origin; no failed request; no CSP violation in the console.
- **Source:** ADR-125, SEC-11. **Status:** TODO

### HUBU-05 - Devices with data and 5,000 rows
- **Steps:** enrol at least 3 real devices (phone and desktop), then fill the registry with 5,000 devices (script); open Devices; filter, sort, select all, bulk revoke 3, open the drawer of a device.
- **Pass:** scrolling stays smooth (rows are windowed, under 100 DOM rows), filter result in under 200 ms, the real device shows online / offline correctly and a revoke ends its session (see HUBA-03 and HUBE-04).
- **Source:** design doc section 5. **Status:** TODO

### HUBU-06 - Invites in full
- **Steps:** create single invites for every role, a bulk batch from a CSV with 5 good and 3 bad lines, print a card, use an invite from a phone, open the same link after use, revoke an unused one.
- **Pass:** errors name the bad lines; the link is shown once; a used invite shows Used; the printed card is complete.
- **Source:** design doc section 5. **Status:** TODO

### HUBU-07 - Organization with data
- **Steps:** create departments and groups, add and remove members, approve and reject join requests (with a reason).
- **Pass:** lists update without reload; a rejection reason appears in the audit trail only.
- **Source:** ADR-123, design doc. **Status:** TODO

### HUBU-08 - Delegation install flow
- **Steps:** hub started with `FLASH_DEV_EMBEDDED_ROOT` unset; follow the awaiting-delegation page (keytool command, copy public key), install the issued certificate in the console, reload.
- **Pass:** state goes from Awaiting to Active, the days-left figure matches, a lower serial is refused with a plain sentence.
- **Source:** ADR-125, SERVER-A. **Status:** TODO

### HUBU-09 - Account flows
- **Steps:** change own password, regenerate recovery codes, reset another administrator's authenticator, disable and enable an administrator, register the browser key again after clearing site data.
- **Pass:** each needs the right step-up or code, shows the new secret / codes exactly once, and ends the affected sessions; the audit trail shows each.
- **Source:** ADR-125. **Status:** TODO

### HUBU-10 - Session expiry and idle
- **Steps:** leave a console open past idle timeout and past the session lifetime; start an action just as the session ends.
- **Pass:** a warning appears before the end, the countdown matches the server, an action that meets an expired session shows the sign-in dialog without losing the typed input, and sign-in returns to the same page.
- **Source:** design doc section 5. **Status:** TODO

### HUBU-11 - Phone as step-up signer (HUBA-12)
- **Steps:** the console's key is the only signer today. Decide whether phones should also sign; if yes, build and test it.
- **Pass:** n/a until decided.
- **Source:** SEC-12. **Status:** BLOCKED (owner decision)


## 4zzzzz. Hub host sealing: key store, publication, sealed chat, changed keys (ADR-126, ERROR-360..363, 2026-10-13)

Built and unit-tested (plus three tests against the real hub in `E2eHostSealingLifecycleTest`); nothing here is device-verified. Needs two phones (or a phone and the Windows app) enrolled in one real hub, both on this build. Capture logcat / the desktop log with the `HUB` tag and the hub's mailbox rows as in HUBE-05.

### HUBH-01 - Two devices exchange a sealed message, switch OFF
- **Setup:** A and B enrolled in the same hub on this build; "Messages through the hub" OFF on both; B switched off or out of LAN reach.
- **Steps:** wait 1 minute after enrolling (key publication), send "sealed test 1" from A to B, read the hub's mailbox row for B, switch B on.
- **Pass:** the row starts with `SEALED_V1.` and contains no readable text; B shows "sealed test 1" from A once; A's bubble shows delivered, not Failed; Settings -> Connection details on both says "Private messages: Ready"; no "Waiting for ..." notice on either chat. Also check the HUB log has no private key material (only a 4x4 hex short fingerprint).
- **Source:** ADR-126, CLI-05. **Status:** TODO

### HUBH-02 - A colleague's key changes after a reinstall
- **2026-11-22 Windows observation:** A pending key change on an installed client matched the peer's Hub key and showed the confirmation above the oldest loaded chat messages. The user decision and subsequent relay send remain to be checked. See ERROR-1045.
- **Steps:** A and B have exchanged one sealed message (HUBH-01). Uninstall and reinstall the app on B (or clear its data), enrol B again with a new invite under the same device id, wait for key publication. On A send "after reinstall".
- **Pass:** A's chat with B shows the notice "B's security key changed" beside the composer at the newest messages. "After reinstall" stays pending and the Hub mailbox for B stays empty, including with "Messages through the hub" on. **Verify key** opens the previous and new codes and **Cancel** keeps the banner. Compare the new code with B's code in Hub connection details. **Trust new key** clears the banner and the outbox sends the sealed message to B. Restart A and verify a new message goes through without another prompt.
- **Source:** ADR-126, ERROR-362. **Status:** TODO

### HUBH-03 - Publication retries while offline and survives a rate limit
- **Steps:** enrol a phone while its Wi-Fi and mobile data are off (use airplane mode right after the enrolment completes if the invite was redeemed in advance), wait 2 minutes, switch the network on; separately re-enrol the same install 6 times in a row quickly.
- **Pass:** offline: Connection details says "Getting ready" and a colleague's directory entry has no key; within about 15 s to a few minutes after the network returns it says "Ready" and the colleague can send sealed messages (key shown in the hub's directory API). Rapid re-enrols: no crash, no error dialog, the state ends "Ready" within about a minute (the rate limit is waited out).
- **Source:** ADR-126, ERROR-360. **Status:** TODO

### HUBH-04 - The key is protected at rest (Android Keystore wrapper) and never backed up
- **Steps:** on a debuggable build, with `adb shell run-as com.transfer.flash`, read `shared_prefs/flash_hub_sealing.xml`; run `adb backup`-style extraction or check the backup rules; move the app data to another phone is NOT possible, so instead clear the Keystore entry by uninstalling and restoring from a cloud backup if available.
- **Pass:** the preference value is opaque (it is not plain PKCS#8 base64, which would start with `MIGH`); the key is absent from the backup / data-extraction output; after a restore the phone makes a NEW key (Connection details says Ready and colleagues see one key-change notice).
- **Source:** ADR-126. **Status:** TODO

### HUBH-05 - Notices read calmly and honestly
- **Steps:** look at (a) a chat with a colleague whose app has not published a key while "Messages through the hub" is OFF and the colleague is offline; (b) the same with the switch ON; (c) a hub-linked group with the switch ON, then OFF; (d) Connection details after a sealed message was tampered with (needs a modified hub) and after a readable message arrived with the switch OFF.
- **Pass:** (a) "Waiting for <name> to update the app", the message is held, not Failed; (b) the message goes out readable and there is no notice; (c) the group notice says the hub can read group messages (ON) or that group messages through the hub are off (OFF), neither says "sealed" or "encrypted"; (d) the counts "Messages not opened" / "Messages not accepted" show a number and no message content ever appears in a chat. No protocol words, codes or stack text in any of it.
- **Source:** ADR-126, ERROR-363, AGENTS section 22. **Status:** TODO

### HUBH-06 - Revoke and unenrol wipe the key
- **Steps:** (a) unenrol a phone from Settings and then read its prefs / key file; check the hub's directory entry for it. (b) Revoke another phone in the admin console and wait for its "removed" notice; read its key store.
- **Pass:** (a) the local sealing key is gone (a new enrolment makes a different key) and the directory shows no key for the device; (b) the revoked phone's key store is empty after it confirms the revocation and no sealing key is served for it.
- **Source:** ADR-126, ADR-124. **Status:** TODO

### HUBH-07 - Windows desktop key file and DPAPI
- **Steps:** enrol the desktop app, wait for "Ready", close it, look at `%USERPROFILE%\.flash\hub\sealing.key` and `sealing-pins.txt` (name may differ on another state dir), copy the key file to another Windows user and try to start a second install with it.
- **Pass:** the file is not readable text (no PKCS#8 header after the first bytes); the other Windows user cannot unprotect it (the second install makes a new key); on Linux (when run there) the file mode is 0600. Sealed messages between the desktop and a phone work as in HUBH-01.
- **Source:** ADR-126. **Status:** TODO

### HUBH-08 - Held messages survive restart and resume after key confirmation
- **Steps:** With a pending key change (HUBH-02) on A and the LAN path unavailable, send two messages to B. Force-stop A, reopen its chat, and use **Verify key** to compare the code with B. Tap **Trust new key**.
- **Pass:** After restart, the banner says messages are waiting beside the composer. Both messages stay pending beyond 15 minutes. After confirmation, both arrive on B, sealed and in order.
- **Source:** ADR-126, ERROR-362. **Status:** TODO

- **Offline restart edge:** Leave a held message queued for more than 30 minutes. Restart the sender with the relay unavailable. Verify the message stays pending. Restore the relay and confirm the matching code. The sender retries before the previous backoff deadline.

### HUBH-09 - Key verification is visible and scoped to the current direct chat
- **Steps:** On installed Windows, Linux and Android builds, open a direct Hub chat with a pending key. Keep a long history and test at the newest messages and after scrolling back. On Android open the keyboard and test with large text and TalkBack. Open verification, cancel, then switch to another chat. Compare the contact's code using the Hub status row in Settings.
- **Pass:** The banner remains in view next to the composer at any scroll position. Pending outgoing text changes the banner copy and is announced without moving accessibility focus. The code dialog shows the current peer's old and new codes, Cancel preserves the pending key, and another chat never inherits the prompt. The contact can read the matching published code.
- **Source:** ERROR-1045, UI-031. **Status:** TODO



## 4zzzzzz. Hub second-pass review fixes (REV-01..REV-16, ADR-127, ERROR-380..395, 2026-10-13)

| ID | Setup / steps | Pass | Source | Status |
|---|---|---|---|---|
| HUBR-01 | Real hub behind nginx or Caddy (`FLASH_TLS_MODE=proxy`, `FLASH_TRUSTED_PROXIES` = the proxy). Enrol and connect 150 devices (or a script) from different addresses. | No device refused by the per-IP cap; log shows distinct client addresses, no WARN about proxy misconfiguration. With the proxy removed from the trusted list, the WARN appears at start. | REV-01, ERROR-380 | TODO |
| HUBR-02 | On Linux and on Windows: start the hub and inspect the permissions of `flash-hub.db*`, `data.key`, `server-identity.pk8`, `setup-token.txt`. | Only the hub's user can read them (mode 600 or an ACL without other principals). The database contains `enc1:` values for TOTP seeds, none in clear. | REV-03, ERROR-382 | TODO |
| HUBR-03 | Delegation revocation drill with a real phone: issue delegation #2, `keytool revoke` serial 1, install via the console (step-up with the phone). | The phone enrolled under #1 is told it is revoked or renews under #2 as designed; the hub log names the revoked serial; the audit shows `revocation.install`. | REV-04, ERROR-383 | TODO |
| HUBR-04 | Enrol a phone with a certificate that expires in a few minutes (short test delegation). Keep the app connected. | About 60 s after expiry the relay closes the session with `ERR_EXPIRED`; the app renews its certificate and reconnects without user action. | REV-05, ERROR-384 | TODO |
| HUBR-05 | Administrator with a console key loses it: use a recovery code to register a new key; try the same with only an authenticator code. | Recovery code works once; the authenticator code alone answers `ERR_SIGNER_EXISTS` and the console says to use a recovery code. | REV-11, ERROR-390 | TODO |
| HUBR-06 | First-run setup with the token typed at the beginning of setup (no token in the URL). | Setup opens only with the token; a second visitor cannot evict the first; `setup/status` reveals nothing else. | REV-07, ERROR-386 | TODO |
| HUBR-07 | `docker compose -f server/docker-compose.example.yml up` with a local `keystore.properties` and a `data.key` in the build context. | Neither file appears in the image (`docker run --rm image ls -R /app`); the hub listens on 127.0.0.1 only. | REV-12, ERROR-391 | TODO |
| HUBR-08 | Delegation hygiene: delete `delegation-serial.txt` and issue again; restart the hub with an older `delegation.cert` in place; start with `FLASH_REQUIRE_ROOT_PIN=true` and no fingerprint. | New serial is higher than any seen; the older file is refused with a log line; the pinless start is refused with a log line naming `FLASH_ROOT_FINGERPRINT`. | REV-16, ERROR-395 | TODO |
| HUBR-11 | Announcements client refuses a foreign/cleartext hub. Enrol a phone with hub A; make the app ask hub B for announcements (edit the stored hub URL to B, or a test build pointed at B) and open Hub > News; then try a plain `http://` hub address with the debug cleartext opt-in off. | The app shows the friendly sentence ("This is not the hub this device is enrolled with." / "The hub address is not a secure address.") and no request (and no bearer) reaches hub B; the same hub with an `https`/host spelling variation still works; with the debug cleartext opt-in on, an `http` hub is accepted. | FIX-1 (2026-10-19 hub review), ERROR-740 | TODO |


### 4zzzzzzz. Owner decisions of 2026-10-13 (ADR-127 addendum, ADR-128)

#### HUBR-09 — Docker image refuses a first delegation without a pin
- **Setup:** build `server/Dockerfile`; start a container with an empty `/data` volume and NO `FLASH_ROOT_FINGERPRINT`; copy a valid `delegation.cert` into the volume.
- **Steps:** start; read the log; try to enrol a device.
- **Pass:** the log says the root pin is required and the first delegation is refused; enrolment stays closed. With `-e FLASH_ROOT_FINGERPRINT=<fingerprint from keytool init-root>` the same volume starts and enrols. With `-e FLASH_REQUIRE_ROOT_PIN=false` and no fingerprint it starts and logs `TRUST ON FIRST USE`.
- **Source:** ADR-127 addendum P-3. **Status:** TODO

#### HUBR-10 — A device's acknowledgement deletes only the named sender's mailbox row
- **Setup:** hub plus devices A, B (senders) and C (recipient, offline). A and B each queue a message with the same id for C.
- **Steps:** C connects, receives both, acknowledges each.
- **Pass:** each acknowledgement carries `from`; the hub deletes the row of that sender only (check the mailbox count after the first acknowledgement is 1, after the second 0). ERROR-396 is fixed in code (the bridge keys duplicates by sender and id): BOTH messages must appear in the chat.
- **Source:** ADR-127 P-6, ERROR-396. **Status:** TODO

#### EXTR-01 — After the `:core:enterprise` extraction nothing behaves differently
- **Setup:** the plan `docs/plans/CORE-ENTERPRISE-EXTRACTION-PLAN.md` is done.
- **Steps:** run the acceptance checklist of the plan (builds, tests, `:server:installDist`, jitpack install line dry run); install the app; enrol a device against a hub and exchange a message.
- **Pass:** every command of the plan's section "Verification" passes with the same test counts as before the move (plus none lost); enrolment, directory and relay chat work on a phone as before.
- **Source:** ADR-128. **Status:** TODO
- Automated part done 2026-10-13: tests, compiles and publish dry run green (see ADR-128 Result). The phone enrolment and chat exchange are still owed.


## 4zzzzzzzzz. Hub integration plans: offline organisation trust, department heads, directory privacy, announcements, Hub tab (ADR-133..138, 2026-10-14)

**PLANNED, NOTHING BUILT.** These tests are written ahead of the work so no owed check is forgotten (AGENTS.md section 35). Each stays `TODO` until its phase exists; the unit-test lists live in the plan files. Roadmap: `docs/plans/FLASH-HUB-INTEGRATION-ROADMAP.md`.

### ORGT — Offline organisation trust (Plan B)

#### ORGT-01 — Chat with an unpaired colleague on the LAN with no internet after one online sync
- **Setup:** Phones A and B enrolled in the same hub, NEVER paired. Both online once (open the app, wait for the colleague list). Then router WAN cable out (LAN only, hub unreachable).
- **Steps:** Open Hub/People or Nearby on A, message B; reply from B.
- **Pass:** Messages arrive both ways over the LAN; the conversation header shows the Colleague chip, not the paired shield; logcat `org.gate.allow` for B; no hub traffic.
- **Source:** ADR-134/135, `docs/plans/HUB-OFFLINE-ORG-TRUST-PLAN.md`. **Status:** TODO (B2 engine and gates built and unit/mutation verified in ORGT-U20..U32; physical device check owed)

#### ORGT-02 — Lease expiry
- **Setup:** As ORGT-01, hub unreachable. Move A's clock forward past the lease (default 30 days).
- **Steps:** Send from B to A and A to B.
- **Pass:** ORG refused (same behaviour as an unpaired peer); the app shows the reconnect sentence; pairing still works; after reconnecting to the hub the lease is valid again.
- **Source:** ADR-134/135, `docs/plans/HUB-OFFLINE-ORG-TRUST-PLAN.md`. **Status:** TODO (B2 lease math and expiry gates built and unit verified in ORGT-U24; physical device check owed)

#### ORGT-03 — TOFU spoof attempt
- **Setup:** Third phone C claims B's device id (debug tool or modified build) and connects to A first.
- **Steps:** Connect C then B to A.
- **Pass:** C is never ORG (fingerprint mismatch); B connects and chats; log shows the TOFU pin replaced by the statement fingerprint; no key material in logs.
- **Source:** ADR-134/135, `docs/plans/HUB-OFFLINE-ORG-TRUST-PLAN.md`. **Status:** TODO (B2 resolver pin replacement built and unit verified in ORGT-U22/U23; physical device check owed)

#### ORGT-04 — Revoked colleague
- **Setup:** B is revoked by the admin console while A is offline and has synced earlier.
- **Steps:** A and B chat on the LAN, then A reconnects to the hub.
- **Pass:** Documented behaviour: B is still ORG for A until A syncs; after sync B is refused. Record the time between revocation and refusal.
- **Source:** ADR-134/135, `docs/plans/HUB-OFFLINE-ORG-TRUST-PLAN.md`. **Status:** TODO (B2 documented snapshot semantics verified in ORGT-U30; physical device check owed)

#### ORGT-05 — Hub restored from an older backup
- **Setup:** Hub database restored from a backup (version goes backwards).
- **Steps:** Phones sync.
- **Pass:** Clients detect the epoch/version change and fully resync; no stale colleagues remain; no crash.
- **Source:** ADR-134/135, `docs/plans/HUB-OFFLINE-ORG-TRUST-PLAN.md`. **Status:** TODO (B1/B2 epoch and version checks built; physical device check owed)

#### ORGT-06 — 5,000-member sync
- **Setup:** Hub with 5,000 members (use the load tool or a script).
- **Steps:** First sync on a mid-range phone; note time, memory, battery.
- **Pass:** Completes within the documented budget; UI never freezes; numbers go in logs/experiments.md.
- **Source:** ADR-134/135, `docs/plans/HUB-OFFLINE-ORG-TRUST-PLAN.md`. **Status:** TODO (B1 engine built, unit benchmark ORGT-U16 passed in EXP-022; physical device check owed)

#### ORGT-07 — Airplane mode in the middle of a sync
- **Setup:** Large directory.
- **Steps:** Start sync, enable airplane mode after the first page, then disable.
- **Pass:** Old snapshot intact during the interruption; next sync completes; no half-applied state.
- **Source:** ADR-134/135, `docs/plans/HUB-OFFLINE-ORG-TRUST-PLAN.md`. **Status:** TODO (B1 atomic multi-page staging built, unit verified in ORGT-U10; physical device check owed)

#### ORGT-08 — Desktop and phone offline colleague chat
- **Setup:** Windows desktop and phone, enrolled, never paired, LAN only.
- **Steps:** Chat both ways.
- **Pass:** Works as ORGT-01; desktop parity of the chip and Settings row.
- **Source:** ADR-134/135, `docs/plans/HUB-OFFLINE-ORG-TRUST-PLAN.md`. **Status:** TODO (B2 desktop wiring complete, unit verified in ORGT-U31; physical device check owed)

#### ORGT-09 — Push-to-talk refused for an ORG peer
- **Setup:** As ORGT-01.
- **Steps:** Start PTT from B to A.
- **Pass:** A refuses (paired-only); no audio plays.
- **Source:** ADR-134/135, `docs/plans/HUB-OFFLINE-ORG-TRUST-PLAN.md`. **Status:** TODO (B2 capability separation built, unit verified in ORGT-U25; physical device check owed)

#### ORGT-10 — Call ring from an ORG peer
- **Setup:** As ORGT-01.
- **Steps:** B calls A.
- **Pass:** A rings with the Colleague label; never auto-answers; accepting works.
- **Source:** ADR-134/135, `docs/plans/HUB-OFFLINE-ORG-TRUST-PLAN.md`. **Status:** TODO (B2 mayRing capability built and unit verified in ORGT-U25; physical device check owed)

#### ORGT-11 — Hub group on the LAN (after Plan B phase B4 and owner acceptance of ADR-135)
- **Setup:** Three enrolled phones in a hub group, joined online, never paired with each other. LAN only.
- **Steps:** Send in the group from each phone.
- **Pass:** Members receive each other's messages; non-members are refused; the unsealed line is shown.
- **Source:** ADR-134/135, `docs/plans/HUB-OFFLINE-ORG-TRUST-PLAN.md`. **Status:** TODO (PLANNED, not built)

#### ORGT-12 — Removal propagation (after B4/B5)
- **Setup:** As ORGT-11, admin removes C from the group while A and B are offline.
- **Steps:** A reconnects to the hub; B only meets A on the LAN.
- **Pass:** A adopts roster v+1 from the hub; B adopts it from A by gossip; C's frames are refused by both.
- **Source:** ADR-134/135, `docs/plans/HUB-OFFLINE-ORG-TRUST-PLAN.md`. **Status:** TODO (PLANNED, not built)

#### ORGT-13 — ECO mode wake for an ORG send
- **Setup:** A in ECO mode, parked sessions.
- **Steps:** Send to B (ORG, not paired).
- **Pass:** The planner dials B within the documented time; message delivered.
- **Source:** ADR-134/135, `docs/plans/HUB-OFFLINE-ORG-TRUST-PLAN.md`. **Status:** TODO (PLANNED, not built)

#### ORGT-14 — Identity key regenerated
- **Setup:** Android device whose identity key is regenerated (IdentityKeyCheck REGENERATE).
- **Steps:** Open the app after regeneration.
- **Pass:** The app shows the identity-changed sentence and ORG trust state IDENTITY_MISMATCH; no crash; re-enrolling restores it.
- **Source:** ADR-134/135, `docs/plans/HUB-OFFLINE-ORG-TRUST-PLAN.md`. **Status:** TODO (PLANNED, not built)

#### ORGT-B01 — Physical device Android Keystore certificate public key binding to identityPublicKeyEncoded
- **Setup:** Physical Android device (running on real hardware with StrongBox or TEE Keystore backing, minSdk 24 / targetSdk 35).
- **Why:** The plain JVM test environment (`androidHostTest`) lacks the `AndroidKeyStore` provider. On the JVM B0.1 is by-construction reading only (`KeystoreFlashCrypto.kt` lines 74-79 and 104-107); physical verification on real hardware was required to prove certificate-to-identity binding.
- **Steps:** Run the instrumentation test or execute a debug probe on a physical phone that instantiates `KeystoreFlashCrypto(context)` and compares `KeystoreFlashCrypto.selfSignedCertificate().publicKey.encoded` with `KeystoreFlashCrypto.identityPublicKeyEncoded`.
- **Pass:**
  - Both fingerprints (SHA-256 in uppercase hex) printed by the probe or instrumentation test runner are strictly equal.
  - The raw public key byte arrays match byte-for-byte (`contentEquals == true`).
- **Source:** ADR-134, `docs/plans/HUB-OFFLINE-ORG-TRUST-PLAN.md` §4 Step B0.1.
- **Status:** PASS (run by an agent session at the owner's request; owner to confirm) [2026-10-14, commit be643a7d, Infinix X6882B, Android 14 (API 34), app 2.1.0-beta; instrumented test: yes; live handshake: yes; mutation: yes]
  - *SUPERSEDED:* `Status: TODO (PLANNED, physical device check owed)`

### DEPH — Department heads and invite roles (Plan A1)

#### DEPH-01 — Head logs into the console
- **Setup:** Org admin created a DEPT_HEAD login for department X.
- **Steps:** Log in with password + TOTP in a browser.
- **Pass:** Only department X appears in Organization, Invites, Groups, Join requests; Audit, Settings, Delegation, Security (other admins) are absent; direct API calls to them return 403/404.
- **Source:** ADR-136, `docs/plans/HUB-DEPARTMENT-HEADS-AND-INVITES-PLAN.md`. **Status:** TODO (PLANNED, not built)

#### DEPH-02 — Head invites an employee
- **Setup:** Head logged in.
- **Steps:** Create an invite (Employee) for department X; enrol a phone.
- **Pass:** Phone joins department X; invites for another department are refused with the sentence.
- **Source:** ADR-136, `docs/plans/HUB-DEPARTMENT-HEADS-AND-INVITES-PLAN.md`. **Status:** TODO (PLANNED, not built)

#### DEPH-03 — Org admin invites a head
- **Setup:** Org admin creates a Department head invite for X.
- **Steps:** Enrol a phone with it.
- **Pass:** Phone shows 'Department head - X'; the department's heads list includes the device.
- **Source:** ADR-136, `docs/plans/HUB-DEPARTMENT-HEADS-AND-INVITES-PLAN.md`. **Status:** TODO (PLANNED, not built)

#### DEPH-04 — Disable a head while logged in
- **Setup:** Head session open.
- **Steps:** Org admin disables the login.
- **Pass:** The head's next request fails and the session is gone.
- **Source:** ADR-136, `docs/plans/HUB-DEPARTMENT-HEADS-AND-INVITES-PLAN.md`. **Status:** TODO (PLANNED, not built)

#### DEPH-05 — Two heads in one department
- **Setup:** Two heads for X.
- **Steps:** Both log in and work simultaneously.
- **Pass:** Both see X only; actions are audited with their usernames.
- **Source:** ADR-136, `docs/plans/HUB-DEPARTMENT-HEADS-AND-INVITES-PLAN.md`. **Status:** TODO (PLANNED, not built)

#### DEPH-06 — Invite first head after creating a department
- **Setup:** Org admin.
- **Steps:** Create a department and choose Invite its first head.
- **Pass:** The invite form opens with role Head and the department preselected.
- **Source:** ADR-136, `docs/plans/HUB-DEPARTMENT-HEADS-AND-INVITES-PLAN.md`. **Status:** TODO (PLANNED, not built)

#### DEPH-07 — Org admin moves a department-less device into a department from the console
- **Setup:** Hub console, org admin logged in; one device enrolled with an invite that left it with **no department** (the owner's case), plus another department already in use.
- **Steps:** Open **Organization → Departments → edit the target department**; use the new **Members** section: **Move a device into this department** and pick the device. Then remove it again with the chip's ✕. Also confirm the same move from **Devices** (row select → **Move to department**, or the device drawer's Department field) still works.
- **Pass:** the department's **Members** list shows the device immediately, the table's member count increments/decrements, `GET /api/v1/directory/people` on that device now returns it under the department (and the device's own bearer/certificate keep the old, blank department until renewal — the hub's `setDepartment` is registry-only; re-enrol or wait for renewal for the certificate to change); a **department head** does **not** see the Members controls on their own department (the API refuses the move with "Only an organisation administrator can move a device.").
- **Source:** owner report 2026-10-19 ("I can't find a way to add them"), `server/.../admin-ui/js/views/organization.js`, `AdminApi.kt` `PUT /admin/api/v1/devices/{id}`. **Status:** TODO (console change is Node-tested only, `server/admin-ui-tests`)

### PRIV — Directory privacy, option C (Plan A2)

#### PRIV-01 — Outsider cannot find a hidden department
- **Setup:** Department H marked hidden; phone P in another department.
- **Steps:** Open People/Departments, search H's member names.
- **Pass:** H and its people never appear; counts do not leak; groups of H not listed.
- **Source:** ADR-137, `docs/plans/HUB-DIRECTORY-PRIVACY-PLAN.md`. **Status:** TODO (PLANNED, not built)

#### PRIV-02 — Insider still sees it
- **Setup:** Phone Q in H.
- **Steps:** Open Departments and People.
- **Pass:** H and its members are visible to Q.
- **Source:** ADR-137, `docs/plans/HUB-DIRECTORY-PRIVACY-PLAN.md`. **Status:** TODO (PLANNED, not built)

#### PRIV-03 — Hidden-department member messages an outsider
- **Setup:** Member of H sends a message to P (hub path).
- **Steps:** Send.
- **Pass:** P's phone accepts and shows the message (lookup by id works); P cannot list H.
- **Source:** ADR-137, `docs/plans/HUB-DIRECTORY-PRIVACY-PLAN.md`. **Status:** TODO (PLANNED, not built)

#### PRIV-04 — Toggling hidden propagates
- **Setup:** Toggle H hidden then visible in the console.
- **Steps:** Pull to refresh on P twice.
- **Pass:** P's list updates both times after a full resync.
- **Source:** ADR-137, `docs/plans/HUB-DIRECTORY-PRIVACY-PLAN.md`. **Status:** TODO (PLANNED, not built)

#### PRIV-05 — Old app with new hub
- **Setup:** App version before this feature.
- **Steps:** Open Browse groups and chat.
- **Pass:** Existing behaviour unchanged.
- **Source:** ADR-137, `docs/plans/HUB-DIRECTORY-PRIVACY-PLAN.md`. **Status:** TODO (PLANNED, not built)

### ANN — Announcements (Plan A3)

#### ANN-01 — Admin posts company-wide from the console
- **Setup:** Several phones online.
- **Steps:** Compose with preview, post.
- **Pass:** Phones receive it in News with a notification showing only the title; unread badge on the Hub tab.
- **Source:** ADR-138, `docs/plans/HUB-ANNOUNCEMENTS-PLAN.md`. **Status:** TODO (PLANNED, not built)

#### ANN-02 — Head posts to own department from the app
- **Setup:** Head phone and an outsider phone.
- **Steps:** Post to the department.
- **Pass:** Department members see it; the outsider never does.
- **Source:** ADR-138, `docs/plans/HUB-ANNOUNCEMENTS-PLAN.md`. **Status:** TODO (PLANNED, not built)

#### ANN-03 — Head cannot post company-wide
- **Setup:** Head phone and head console.
- **Steps:** Try company-wide posting.
- **Pass:** Refused with the exact sentence; server returns 403.
- **Source:** ADR-138, `docs/plans/HUB-ANNOUNCEMENTS-PLAN.md`. **Status:** TODO (PLANNED, not built)

#### ANN-04 — Offline phone catches up
- **Setup:** Phone offline, 3 announcements posted, edit one, delete one.
- **Steps:** Reconnect.
- **Pass:** Feed shows the final state; deleted one is gone; unread count correct.
- **Source:** ADR-138, `docs/plans/HUB-ANNOUNCEMENTS-PLAN.md`. **Status:** TODO (PLANNED, not built)

#### ANN-05 — Search
- **Setup:** Console and app online and offline.
- **Steps:** Search a word in a title and a body.
- **Pass:** Console search is server-side; the app offline searches cached items; outsiders cannot find department-only text.
- **Source:** ADR-138, `docs/plans/HUB-ANNOUNCEMENTS-PLAN.md`. **Status:** TODO (PLANNED, not built)

#### ANN-06 — Edit and delete propagate
- **Setup:** Admin edits and deletes.
- **Steps:** Watch phones.
- **Pass:** Edited label and delete within seconds when connected; after reconnect otherwise.
- **Source:** ADR-138, `docs/plans/HUB-ANNOUNCEMENTS-PLAN.md`. **Status:** TODO (PLANNED, not built)

#### ANN-07 — Pinned order and limit
- **Setup:** Pin four announcements in one scope.
- **Steps:** Pin.
- **Pass:** The fourth pin is refused with the sentence; pinned first in the list.
- **Source:** ADR-138, `docs/plans/HUB-ANNOUNCEMENTS-PLAN.md`. **Status:** TODO (PLANNED, not built)

#### ANN-08 — Hub restored from backup
- **Setup:** Restore an older hub database.
- **Steps:** Phones refresh.
- **Pass:** Epoch change forces a full resync, no duplicates.
- **Source:** ADR-138, `docs/plans/HUB-ANNOUNCEMENTS-PLAN.md`. **Status:** TODO (PLANNED, not built)

#### ANN-09 — Old app with new hub
- **Setup:** Previous app version.
- **Steps:** Chat and browse as usual.
- **Pass:** No crash, no unknown-frame problem.
- **Source:** ADR-138, `docs/plans/HUB-ANNOUNCEMENTS-PLAN.md`. **Status:** TODO (PLANNED, not built)

#### ANN-10 — Notification tap on a cold start
- **Setup:** App swiped away.
- **Steps:** Tap the notification.
- **Pass:** Hub > News opens the announcement.
- **Source:** ADR-138, `docs/plans/HUB-ANNOUNCEMENTS-PLAN.md`. **Status:** TODO (PLANNED, not built)

#### ANN-11 — Background delivery (experiment)
- **Setup:** Screen off 30 minutes on Samsung and Infinix.
- **Steps:** Post.
- **Pass:** Record when the notification arrives; do not claim support (record in logs/experiments.md).
- **Source:** ADR-138, `docs/plans/HUB-ANNOUNCEMENTS-PLAN.md`. **Status:** TODO (PLANNED, not built)

### HUBT — Hub tab UI-058 (Plan A4)

#### HUBT-01 — Enrol: Hub replaces Transfers
- **Setup:** Unenrolled phone on the Transfers tab.
- **Steps:** Enrol with a link.
- **Pass:** Tab becomes Hub; user stays on Transfers (pushed) and back goes to Chats; Transfers button with an active indicator appears in the top bar.
- **Source:** ADR-133, `docs/plans/HUB-TAB-IMPLEMENTATION-PLAN.md`. **Status:** TODO (PLANNED, not built)

#### HUBT-02 — Unenrol or revoke
- **Setup:** Enrolled phone on Hub.
- **Steps:** Unenrol (and separately revoke from the console).
- **Pass:** Tab returns to Transfers; app lands on Chats with the hub notice; no crash.
- **Source:** ADR-133, `docs/plans/HUB-TAB-IMPLEMENTATION-PLAN.md`. **Status:** TODO (PLANNED, not built)

#### HUBT-03 — 5,000 people
- **Setup:** Hub with 5,000 members.
- **Steps:** Scroll and search the People segment.
- **Pass:** No jank; memory within budget; numbers in logs/experiments.md.
- **Source:** ADR-133, `docs/plans/HUB-TAB-IMPLEMENTATION-PLAN.md`. **Status:** TODO (PLANNED, not built)

#### HUBT-04 — Message an unpaired colleague (hub online)
- **Setup:** Two enrolled phones, not paired.
- **Steps:** People > person > Message.
- **Pass:** Conversation opens and the message is delivered.
- **Source:** ADR-133, `docs/plans/HUB-TAB-IMPLEMENTATION-PLAN.md`. **Status:** TODO (PLANNED, not built)

#### HUBT-05 — Same offline on the LAN (needs Plan B)
- **Setup:** As ORGT-01.
- **Steps:** People > Message with the hub unreachable.
- **Pass:** Works from the cached list.
- **Source:** ADR-133, `docs/plans/HUB-TAB-IMPLEMENTATION-PLAN.md`. **Status:** TODO (PLANNED, not built)

#### HUBT-06 — News flow (needs Plan A3)
- **Setup:** See ANN-01.
- **Steps:** Read, open reader, mark read, pin.
- **Pass:** Matches the design doc.
- **Source:** ADR-133, `docs/plans/HUB-TAB-IMPLEMENTATION-PLAN.md`. **Status:** TODO (PLANNED, not built)

#### HUBT-07 — Hidden department (needs Plan A2)
- **Setup:** See PRIV-01.
- **Steps:** Departments segment.
- **Pass:** Hidden department not shown to outsiders.
- **Source:** ADR-133, `docs/plans/HUB-TAB-IMPLEMENTATION-PLAN.md`. **Status:** TODO (PLANNED, not built)

#### HUBT-08 — Tablet rail and detail pane
- **Setup:** Tablet or large window.
- **Steps:** Use the Hub tab.
- **Pass:** List/detail layout works, selection preserved on resize.
- **Source:** ADR-133, `docs/plans/HUB-TAB-IMPLEMENTATION-PLAN.md`. **Status:** TODO (PLANNED, not built)

#### HUBT-09 — Desktop sidebar and Transfers button
- **Setup:** Windows app.
- **Steps:** Use Hub and Transfers.
- **Pass:** Sidebar shows Hub, Transfers in the list header, shortcuts behave.
- **Source:** ADR-133, `docs/plans/HUB-TAB-IMPLEMENTATION-PLAN.md`. **Status:** TODO (PLANNED, not built)

#### HUBT-10 — Accessibility pass
- **Setup:** Dark mode, 200 % font, RTL, reduced motion, TalkBack.
- **Steps:** Walk through all segments.
- **Pass:** Everything readable and operable; announcements read in a sensible order.
- **Source:** ADR-133, `docs/plans/HUB-TAB-IMPLEMENTATION-PLAN.md`. **Status:** TODO (PLANNED, not built)

#### HUBT-11 — Process death on Hub
- **Setup:** Hub selected.
- **Steps:** Kill the process and reopen.
- **Pass:** Hub restored; if unenrolled meanwhile, Chats.
- **Source:** ADR-133, `docs/plans/HUB-TAB-IMPLEMENTATION-PLAN.md`. **Status:** TODO (PLANNED, not built)

#### HUBT-12 — Notification tap to Hub on a cold start
- **Setup:** See ANN-10.
- **Steps:** Tap.
- **Pass:** Opens the right item.
- **Source:** ADR-133, `docs/plans/HUB-TAB-IMPLEMENTATION-PLAN.md`. **Status:** TODO (PLANNED, not built)

#### HUBT-13 — Upgrade from the old layout
- **Setup:** Enrolled phone with the previous build.
- **Steps:** Update the app.
- **Pass:** Hub tab present, one-time tip about Transfers shown once.
- **Source:** ADR-133, `docs/plans/HUB-TAB-IMPLEMENTATION-PLAN.md`. **Status:** TODO (PLANNED, not built)

#### HUBT-14 — Older hub fallback
- **Setup:** Hub without the new routes.
- **Steps:** Open Hub.
- **Pass:** People works through the fallback or shows the exact not-supported sentences.
- **Source:** ADR-133, `docs/plans/HUB-TAB-IMPLEMENTATION-PLAN.md`. **Status:** TODO (PLANNED, not built)


<!-- folded 2026-10-15 from logs/streams/S1-org-trust/backlog-additions.md; ADR numbers kept as written there -->
## Folded from stream S1-org-trust (backlog-additions)

# Stream S1-org-trust: Device Test Backlog Additions

Canonical backlog entries owed for physical device testing per Plan B §4 / §11:

## ORGT-01 — Offline 1:1 chat with unpaired colleague after prior sync
- **Preconditions:** Devices A and B are enrolled in the same organization and have performed at least one successful directory sync. Both devices connect to a local Wi-Fi router with the WAN/internet cable physically disconnected. Devices A and B have never paired.
- **Action:** Device A opens the Nearby screen or Contacts/Directory list, selects Colleague B (labeled "Colleague"), and sends a 1:1 text message.
- **Expected:** Message delivers directly over LAN TLS without reaching the hub; Device B displays message and sender with "Colleague" chip.
- **Status:** OWED (Physical device test).

## ORGT-02 — Lease expiry via device clock rollback and forward advancement
- **Preconditions:** Device A is enrolled and synced with 30-day offline grace period.
- **Action:**
  1. Advance Device A system clock by 31 days while offline.
  2. Roll back Device A system clock by 10 minutes (exceeding 5-minute skew tolerance).
- **Expected:** In both cases, `OrgPeerResolver` transitions to `OrgLease.Expired` (`reason = TIME` / `CLOCK`), emits `org.lease.expired`, and disables ORG chat with honest notice: "Reconnect to your company network to chat with colleagues who are not paired with you" or "Your device clock looks wrong". Paired chats continue to work.
- **Status:** OWED (Physical device test).

## ORGT-03 — TOFU spoof attempt against colleague device ID
- **Preconditions:** Device A connects to LAN. Rogue Device C connects and advertises Device B's `deviceId` with an uncertified ephemeral key, creating a TOFU pin in Device A's store. Legitimate Device B then connects with the certified statement key.
- **Action:** Device B initiates handshake with Device A.
- **Expected:** Device A replaces the stale TOFU pin with the authoritative statement fingerprint (`org.pin.replaced`), closes the rogue session, and admits Device B as a verified Colleague.
- **Status:** OWED (Physical device test).

## ORGT-04 — Revoked colleague stays chat-able offline until sync, refused after
- **Preconditions:** Devices A and B are colleagues chatting offline. Hub admin revokes Device B.
- **Action:**
  1. A and B continue chatting while router internet remains disconnected.
  2. Router internet is reconnected; Device A syncs directory with hub.
  3. Device A attempts to chat with Device B.
- **Expected:** While offline, chat continues until lease expiry. After Device A syncs tombstone, subsequent messages to B are blocked with: "This person is no longer part of your organisation."
- **Status:** OWED (Physical device test).

## ORGT-05 — Hub database restore from backup (version rollback)
- **Preconditions:** Device A has synced directory version 12. Hub database is restored from backup to version 8.
- **Action:** Device A performs directory sync against restored hub.
- **Expected:** Client detects monotonic version drop (`epoch` reset or version < stored), discards local snapshot, and executes a full resync without data corruption.
- **Status:** OWED (Physical device test).

## ORGT-08 — Desktop <-> phone offline colleague chat
- **Preconditions:** Desktop client and Android phone enrolled in the same org, connected to same offline Wi-Fi subnet.
- **Action:** Send 1:1 chat and delivery receipt between desktop and phone.
- **Expected:** Interoperability verified; both hosts show "Colleague" chip and message delivered.
- **Status:** OWED (Physical device test).

## ORGT-09 — PTT refused for an ORG colleague
- **Preconditions:** Device A receives connection from unpaired Colleague B.
- **Action:** Colleague B attempts to initiate Push-to-Talk audio stream to Device A.
- **Expected:** `PeerTrustPolicy.mayPushToTalk` denies frame; PTT audio does not play; PTT UI control remains disabled for unpaired colleagues.
- **Status:** OWED (Physical device test).

## ORGT-10 — Incoming call ringing from an ORG colleague
- **Preconditions:** Unpaired Colleague B calls Device A over LAN.
- **Action:** Device B rings Device A.
- **Expected:** Device A incoming call screen rings, displaying caller name with "Colleague" badge; auto-answer is strictly rejected; answering establishes WebRTC session.
- **Status:** OWED (Physical device test).

## ORGT-13 — ECO mode wake for ORG send
- **Preconditions:** Device A in battery saver / ECO mode with outbox message queued for Colleague B.
- **Action:** `RememberedRoutes` and connection planner evaluate candidates.
- **Expected:** Colleague B is retained in active dial candidate set (capped at 8) and dialed on demand to flush outbox.
- **Status:** OWED (Physical device test).

## ORGT-14 — Device identity key regenerated
- **Preconditions:** Device A undergoes Android Keystore key regeneration (`IdentityKeyAction.REGENERATE`).
- **Action:** Device A restarts and connects to LAN.
- **Expected:** Client detects SPKI mismatch against enrolled statement, enters `IDENTITY_MISMATCH` degraded state, displays: "Your device identity changed. Rejoin your organisation to chat with colleagues again." No silent crash or silent un-enrolment.
- **Status:** OWED (Physical device test).


<!-- folded 2026-10-15 from logs/streams/S2-server/backlog-additions.md; ADR numbers kept as written there -->
## Folded from stream S2-server (backlog-additions)

# S2-server backlog additions (fragment; integrator appends to `docs/testing/TEST-BACKLOG.md` §4zzzzzzzzz)

## PRIV — Directory privacy, option C (Plan A2, S2 built 2026-10-14, unit-tested only)

### PRIV-01 — outsider cannot find a hidden department
- Setup: hub with departments Alpha (visible) and Executive (hidden); phone P enrolled in Alpha.
- Steps: on P, open Hub tab → People; search "Executive"; list departments.
- Pass: no Executive department, people or groups appear; search shows zero rows with the normal empty shape. Source: A2 §7. Status: TODO.

### PRIV-02 — insider can
- Setup: phone Q enrolled in Executive (hidden).
- Steps: on Q, open People; list departments and groups.
- Pass: Executive, its people and its groups are listed with names and online dots. Source: A2 §7. Status: TODO.

### PRIV-03 — hidden-department member can message an outsider and the outsider's phone accepts it
- Setup: Q (Executive) messages P (Alpha) by known id / directory lookup.
- Steps: Q sends a 1:1 message to P while both online (hub reachable).
- Pass: P receives and can reply; no "unknown sender" rejection. Check log for `directory.lookup.hit`. Source: A2 §7. Status: TODO.

### PRIV-04 — toggling hidden updates a phone's list after refresh
- Setup: P shows Beta department; admin hides Beta in the console.
- Steps: on P, refresh the directory (next update); admin un-hides; refresh again.
- Pass: Beta disappears after the first refresh and reappears after the second; existing conversations stay. Source: A2 §7. Status: TODO.

### PRIV-05 — old app + new hub
- Setup: old app (pre-A2) enrolled; hub runs A2.
- Steps: browse groups, read own-department members on the old app.
- Pass: old shapes work; new departments appear as names (old UI handles them); nothing crashes. Source: A2 §5/§7. Status: TODO.


<!-- folded 2026-10-15 from logs/streams/S3-hubtab/backlog-additions.md; ADR numbers kept as written there -->
## Folded from stream S3-hubtab (backlog-additions)

# S3 backlog additions (merge into docs/testing/TEST-BACKLOG.md section 4zzzzzzzzz)

Existing HUBT-01, 02, 08, 09, 11, 12, 13 are now BUILT for the shell (H0-H5), unit-tested, not device-verified; their Status stays TODO (BUILT, not device-verified).

#### HUBT-15 — Hub and Announcement icon look
- **Setup:** Debug build, enrolled phone (any), light and dark.
- **Steps:** Look at the Hub tab icon selected/unselected; open the Hub screen.
- **Pass:** The building glyph matches the stroke weight and keylines of Chats/Nearby/Settings at 24 dp; readable at 200 % font scale. Announcement (megaphone) is not on a screen yet.
- **Source:** `docs/ui/icon-system.md` addendum 2026-10-14. **Status:** TODO

#### HUBT-16 — Chat-list top bar at 320 dp and 200 % font
- **Setup:** Enrolled phone, display size small, font 200 %.
- **Steps:** Open Chats.
- **Pass:** All five actions (LAN, Search, New group, Join link, Transfers) fit or overflow per `docs/ui/chat-list.md`; Transfers stays tappable at 48 dp and the title is not unreadably truncated. (Known risk: no overflow menu yet.)
- **Source:** UI-058 H5. **Status:** TODO

#### HUBT-17 — Transfers indicator and list scroll cost
- **Setup:** Enrolled phone, start a 2 GB transfer, scroll Chats with 100+ chats.
- **Steps:** Watch the Transfers indicator and the chat-list frame rate.
- **Pass:** Indicator shows the active count (99+ cap), spoken as "Transfers, N active"; no new jank vs an unenrolled phone (EXP-012).
- **Source:** UI-058 H5. **Status:** TODO

#### HUBT-18 — Desktop: leave a pushed Transfers
- **Setup:** Enrolled Windows desktop with a conversation selected.
- **Steps:** Press Ctrl+2, then Esc (twice if a transfer row is selected); also use the tray "Transfers".
- **Pass:** Ctrl+2 opens Transfers over Chats; Esc closes the detail pane first, then returns to Chats; sidebar keeps Chats highlighted.
- **Source:** UI-058 H4. **Status:** TODO

#### HUBT-19 — Browse department groups still reachable
- **Setup:** Enrolled phone and desktop.
- **Steps:** Open the Hub tab, tap "Browse department groups".
- **Pass:** The existing groups sheet opens; the chat-list top bar no longer has that icon.
- **Source:** UI-058 H5 (placeholder keeps the action until H7). **Status:** TODO
### Server directory sync, night fixes 2026-10-14 (ORGT-S20..S22, unit-level)
- `ORGT-S20` bad cursor is rejected (400 on the route), `ORGT-S21` 90-day tombstone pruning forces a full resync behind the watermark, `ORGT-S22` the watermark survives a restart. Status: PASS in unit tests 2026-10-14. Owed on a real hub: `DEMO-01` run `docs/plans/HUB-DEMO-RUNBOOK.md` end to end with a real device (admin setup, enrol, directory sync, removal reaching the device). Status: TODO.

### DEMO-02 — Department-head invite enrols on the fixed demo hub (ERROR-400)
- **Setup:** restart the demo hub without `-Fresh` (`powershell -File tools\demo-server.ps1`); the dev delegation is reissued with `enrol:dept_admin`.
- **Steps:** (1) console: create an invite with role department head, department `software`. (2) Join from the app. (3) Also try a hub started with a delegation that lacks `enrol:dept_admin`: creating the same invite must be refused in the console with the sentence naming `enrol:dept_admin`.
- **Pass:** step 2 enrols and the audit log shows `device.enroll` (not `device.enroll.refused`); step 3 shows the authored sentence, no invite is created; a hub that refuses at enrolment shows the "not allowed to enrol this kind of device" sentence, not "check the link".
- **Source:** ERROR-400, `logs/streams/V-verifier/report-3.md` DEFECT-017.
- **Status:** TODO

## ORGT B4 - Hub groups on the LAN (Plan B Phase B4, built 2026-10-15, unit-tested only)

- **ORGT-11** Hub group works with no internet. Setup: two enrolled phones that are members of one hub group, synced once, then hub unreachable.
  Steps: send a group message each way over the LAN. Pass: both arrive; log `org.roster.adopted` or the stored roster is used; header text shows once.
  Source: plan section 10. Status: TODO
- **ORGT-12** Removal by gossip. Setup: three members; admin removes C on the hub; A syncs, B does not. Steps: A and B meet on the LAN, then C sends to B.
  Pass: B adopts the newer roster from A (`org.roster.adopted via=gossip`) and refuses C's message. Status: TODO
- **ORGT-13** Expired roster. Steps: keep a phone offline past `offlineGraceDays` (or advance the clock). Pass: group messages from members are refused. Status: TODO
- **ORGT-14** Add member disabled. Steps: open a hub group's members sheet. Pass: no "Add members"; admin text says members are set by your administrator. Status: TODO
- **ORGT-15** Legacy and v2 groups unchanged after upgrade (schema 15 to 16 on a real install, without clearing data). Pass: old groups still chat. Status: TODO
- **ORGT-16** ORG-only member in a hub group has no PTT and cannot create groups. Status: TODO

## 4zzzzzzzzz — Announcements (Plan A3, Stream S2, 2026-10-15)

### ANN-01 — Admin posts company-wide from console
- **Setup:** Hub running; Android phone and desktop enrolled and connected over relay.
- **Steps:** In console (/admin/ui/#announcements), org admin posts a company-wide announcement.
- **Pass:** Both phone and desktop receive push hint, fetch changes feed, display announcement in News, and trigger local notification (Plan A4/H6+ UI).
- **Source:** Plan A3 §10.
- **Status:** TODO

### ANN-02 — Department head posts to own department from app; outsiders do not see it
- **Setup:** User A is head of Engineering; User B is member of Marketing; User C is member of Engineering.
- **Steps:** User A posts announcement scoped to Engineering.
- **Pass:** User C receives and sees announcement; User B does not receive it and search/feed queries from User B return 0 results.
- **Source:** Plan A3 §10, §3.3.
- **Status:** TODO

### ANN-03 — Department head cannot post company-wide
- **Setup:** User A is department head (not org admin).
- **Steps:** User A attempts to post an announcement with `scope="org"`.
- **Pass:** Hub returns `403 ERR_FORBIDDEN` (`org_ann_not_allowed`); app displays "You can only post announcements for your own department."
- **Source:** Plan A3 §10, §3.3.
- **Status:** TODO

### ANN-04 — Offline phone catches up on reconnect
- **Setup:** Phone goes into airplane mode; admin posts 3 announcements and deletes 1 on hub.
- **Steps:** Phone reconnects to Wi-Fi/relay.
- **Pass:** Phone catches up via `since=<seq>`, downloads 2 active announcements and 1 tombstone, stores in Room, updates unread counter.
- **Source:** Plan A3 §10, §3.4.
- **Status:** TODO

### ANN-05 — Search in console and app
- **Setup:** 20 announcements posted across org and departments with distinct keywords.
- **Steps:** Search keywords in console search bar and app search query (`q=<query>`).
- **Pass:** FTS5/LIKE fallback matches keywords; punctuation and operators do not crash; department scoping filters correctly.
- **Source:** Plan A3 §10, §3.1.
- **Status:** TODO

### ANN-06 — Edit and delete propagate to devices
- **Setup:** Active announcement on hub.
- **Steps:** Admin edits text, then later deletes it.
- **Pass:** Edits update Room cache on devices with updated seq; delete marks item tombstoned/deleted locally; unread count decrements if unread.
- **Source:** Plan A3 §10, §4.2.
- **Status:** TODO

### ANN-07 — Pinned announcements display order and pin limits
- **Setup:** 5 announcements posted.
- **Steps:** Admin pins 3 announcements; attempts to pin a 4th; unpins one and pins the 4th.
- **Pass:** Pinned items sort to the top; 4th pin attempt returns `400 ERR_PIN_LIMIT`; unpinning succeeds; pin order persists across restarts.
- **Source:** Plan A3 §10, §3.1.
- **Status:** TODO

### ANN-08 — Hub restore from backup / epoch drop
- **Setup:** Hub restored from backup where monotonic `seq` is lower than client's cached seq.
- **Steps:** Client attempts changes sync with `since=<higherSeq>`.
- **Pass:** Hub returns `fullResync=true`; client clears local announcements and performs fresh full resync without data corruption.
- **Source:** Plan A3 §10, §3.4.
- **Status:** TODO

### ANN-09 — Old app + new hub interoperability
- **Setup:** Old client build without announcements feature connecting to Plan A3 hub.
- **Steps:** Hub broadcasts `AnnouncementEvent` frame to relay sessions.
- **Pass:** Old client ignores frame without closing session; old client functionality unaffected; new hub serves existing routes unchanged.
- **Source:** Plan A3 §10, §3.5.
- **Status:** TODO

### ANN-10 — Notification tap cold start
- **Setup:** App killed in background.
- **Steps:** Tap on incoming announcement system notification.
- **Pass:** App cold-starts and deep-links directly to News / Announcement detail view (Plan A4).
- **Source:** Plan A3 §10.
- **Status:** TODO

### ANN-11 — Transsion / background delivery observation
- **Setup:** Infinix / Transsion device with background freezer active.
- **Steps:** Send announcement while screen is off.
- **Pass:** Observe whether FCM or persistent relay wake delivers announcement; record behavior in logs/experiments.md without claiming universal background support.
- **Source:** Plan A3 §10, §21 of AGENTS.md.
- **Status:** TODO

## ORGPAIR and CERT - one-tap pairing and certificate cap (built 2026-10-15, unit-tested only)

- **CERT-01** New install's identity certificate ends no later than 2049. Steps: fresh install on a handset (owner does this, never wipe an existing install), read the certificate notAfter from the debug screen or `IdentityKeyBindingInstrumentedTest`. Pass: notAfter year is at most 2049 and not 19xx. Source: ERROR-402. Status: TODO
- **ORGPAIR-01** Pair from directory. Setup: two enrolled phones, same org, connected on the LAN, not paired. Steps: (UI hook comes with the Hub tab H8) call pair on the colleague. Pass: probe `org.pair.directory`; colleague appears under paired devices. Source: ADR-164. Status: TODO
- **ORGPAIR-02** Refused when not connected. Steps: colleague offline, try to pair. Pass: sentence "Flash can pair with a colleague only while you are connected to them..." and probe `org.pair.refused`. Status: TODO
- **ORGPAIR-03** One-sided pairing: A paired B, B did not pair A. Pass: PTT from A to B is refused on B until B pairs A. Status: TODO

## SEALID - paired identity vs hub directory (built 2026-10-15, unit-tested only)

- **SEALID-01** Pair two phones by code, send a 1:1 through the hub (peer offline). Pass: delivered sealed as before. Source: ADR-165. Status: TODO
- **SEALID-02** Mismatch. Setup: paired colleague; a test hub whose directory serves a different identity key for them (dev hub only). Pass: message held, notice "key does not match", nothing in the relay log, no Continue button. Status: TODO
- **SEALID-03** Unpaired colleague unchanged (TOFU pin and Continue flow on key change). Status: TODO

## ORGT B4 follow-ups (built 2026-10-15, unit-tested only)

- **ORGT-17** Admin adds me to a hub group: after the next directory sync the chat appears (no join step) and works over the LAN. Status: TODO
- **ORGT-18** Revoke a delegate on the hub; after the next sync a roster signed by it is refused (probe `org.roster.rejected reason=REVOKED`). Status: TODO

Status of existing rows after H6-H10 (BUILT = implemented and unit-tested, NOT device-verified; the Status field stays TODO until the owner runs them):

- HUBT-01, 02, 08, 09, 11, 12, 13, 16, 17, 18, 19: BUILT. HUBT-19 now reads: "Review group join requests" in the Groups segment opens the old sheet (the
  chat-list top bar icon and the placeholder button are gone).
- HUBT-03 (5,000 people): the view maths are measured synthetically (`logs/streams/C-hub-tab/experiments-additions.md`, EXP-C1); scroll and search on a
  phone is still owed.
- HUBT-04 (Message unpaired, hub online), HUBT-05 (offline on the LAN), HUBT-06 (news flow), HUBT-07 (hidden department), HUBT-10 (accessibility),
  HUBT-14 (older hub): BUILT, TODO.

New rows. Every Pass condition is something the owner can see on the screen or in the log.

#### HUBT-20 - Unread badge on the Hub tab
- **Setup:** Enrolled phone A, and an admin console that can post announcements (Plan A3). Phone A on Chats.
- **Steps:** Post two org announcements. Look at the bottom bar (phone) / sidebar and bottom tabs (desktop). Open the Hub, scroll News until both cards are at least 60 % visible for one second.
- **Pass:** Badge shows 2, then 1, then disappears as the cards are read; spoken as "Hub, 2 unread"; the count survives an app restart; no badge while the Hub segment is hidden by a revoked enrolment.
- **Source:** UI-058 H9. **Status:** TODO

#### HUBT-21 - News: post, edit, pin, delete, conflict
- **Setup:** Enrolled phone with posting rights (department head and an org admin variant).
- **Steps:** Post with Audience set to your department. Edit the title. Pin it. Delete it. On a second device edit the same item and then edit it here with the old copy open.
- **Pass:** Each action shows its result in the card without a restart; the conflict shows the Plan A3 sentence and keeps the draft; the draft is still there after a failed post and after the app is killed (`HubUiPrefs` / `DesktopHubUiPrefs` as `FlashHubDraftStore`) and is gone after you unenrol; a person without rights sees no New / Edit / Pin / Delete.
- **Source:** UI-058 H7, Plan A3 section 9 sentences. **Status:** TODO

#### HUBT-22 - People: search, filter, letters
- **Setup:** Hub with at least 200 members including names with accents (for example "Émile", "Zoë") and two people with the same name.
- **Steps:** Type "emile"; filter by a department; clear. Tap a letter header region while scrolling.
- **Pass:** "emile" finds "Émile"; the two same-named people show their department and a 4-character id tail; headers stay sticky; the empty state sentence names the query.
- **Source:** UI-058 H7. **Status:** TODO

#### HUBT-23 - Message colleague: paired, unpaired, double tap
- **Setup:** Phones A, B, C enrolled in one org; A and B paired, A and C not paired.
- **Steps:** On A open People > B > Message. Then People > C > Message and tap Message twice quickly. Then tap Message and immediately open another person.
- **Pass:** B opens the existing conversation (no second one is created). C opens one conversation, not two; the button reads "Opening the conversation" while busy; leaving the person before the answer arrives does not open a chat for the old person; a refused start shows the exact Plan B sentence, never a code.
- **Source:** UI-058 H8, ORGT-U26. **Status:** TODO

#### HUBT-24 - Call from the person sheet
- **Setup:** A and B on the same Wi-Fi; one case unpaired but org-verified, one case on different networks.
- **Steps:** Open the person; look for Call; place the call. Repeat with B off the LAN.
- **Pass:** Call is offered only when B shows "On your network" and the existing call gate allows it; the call starts through the normal call screen; off the LAN there is no Call button; an unverified, unpaired person never has it.
- **Source:** UI-058 H8, `PeerTrustPolicy.mayRing`. **Status:** TODO

#### HUBT-25 - Route from a notification or the command line, cold start
- **Setup:** Debug build, enrolled. Android: app force-stopped. Desktop: app closed.
- **Steps:** Android: `adb shell am start -n com.transfer.flash/.MainActivity -e com.transfer.flash.extra.HUB_ROUTE hub/announcement/<id>` and again with `hub/person/<deviceId>`. Desktop: start with `--hub-route=hub/announcement/<id>`. Repeat with a garbage value (`hub/person/../x`).
- **Pass:** The Hub opens on News with that announcement, or on the person; garbage is ignored and the app opens normally; the route is applied once (rotate / return does not reopen it).
- **Source:** UI-058 H9 (explicit extra, no new manifest filter). **Status:** TODO

#### HUBT-26 - Route when not enrolled
- **Setup:** Unenrolled phone.
- **Steps:** Run the HUBT-25 commands.
- **Pass:** The app lands on Chats and shows "This device is not part of an organisation."; no Hub tab appears; Transfers is unchanged.
- **Source:** UI-058 H9. **Status:** TODO

#### HUBT-27 - Wide layouts
- **Setup:** Tablet or foldable (width at least 840 dp) and the Windows desktop at three window widths.
- **Steps:** Open each segment, open a person, a department, an announcement; resize across 840 dp with a detail open.
- **Pass:** List left, detail right at 840 dp and above; below it the detail is a sheet or full-screen reader; the selection survives the resize; Esc / close returns to the list.
- **Source:** UI-058 H7. **Status:** TODO

#### HUBT-28 - TalkBack and reduce motion
- **Setup:** TalkBack on, then "Remove animations" on.
- **Steps:** Swipe through the Hub: status strip, segments, a person row, an announcement card, a group row, the composer.
- **Pass:** Segments are announced as tabs with selected state; each person row is one sentence (name, department, role, paired, online); the card actions are reachable; status-strip changes are announced politely; no motion with animations removed.
- **Source:** UI-058 H7. **Status:** TODO

#### HUBT-29 - Groups segment: join, pending, review requests
- **Setup:** Org with an open group, an approval group, and an admin phone.
- **Steps:** Join the open group; ask to join the approval group; on the admin phone tap "Review group join requests".
- **Pass:** Open group shows Open after joining; approval group shows a waiting state; the admin sees the old requests sheet and approving updates the member's row; a non-admin never sees the review action.
- **Source:** UI-058 H7 (supersedes the Browse sheet as the front door). **Status:** TODO

#### HUBT-30 - Status strip honesty
- **Setup:** Enrolled phone.
- **Steps:** (1) Airplane mode after a sync. (2) Wait until the lease is near its end (or set the phone clock forward, then restore it). (3) Revoke the device in the console. (4) Use a hub without announcements support.
- **Pass:** (1) cached people still show, strip says the list is the last one loaded; (2) strip asks to reconnect to the company network; (3) Hub shows the revoked state and nothing from the directory; (4) News says the server does not support news, People still works.
- **Source:** UI-058 H6/H7 (`HubFacade`, `newsUnsupported`). **Status:** TODO

#### HUBT-31 - Transfers moved tip and last segment
- **Setup:** Phone that has the unenrolled layout, then enrols.
- **Steps:** Enrol; open the Hub; dismiss the tip; kill and restart; choose People; restart.
- **Pass:** The tip "Transfers moved to the top bar." appears once and never again; the Hub reopens on the last segment you used, or News when unread news exists; unenrolling and re-enrolling does not crash on stale prefs.
- **Source:** UI-058 H9 (`HubUiPrefs`, `DesktopHubUiPrefs`). **Status:** TODO

#### HUBT-32 - Transfers notification actions while enrolled
- **Setup:** Enrolled phone, a transfer running.
- **Steps:** Tap the transfer notification and each of its actions (Pause, Cancel, Open) from the shade, once with the app in the background and once killed.
- **Pass:** Each action works as before; the app shows Transfers pushed over Chats with the Hub tab still present.
- **Source:** UI-058 H9. **Status:** TODO

- **HUBT-33** Pair from the person sheet (wired 2026-10-15 to `pairColleagueFromDirectory`, ADR-164). Setup: two enrolled phones, same org, connected on the LAN, not paired. Steps: Hub > People > the colleague > Pair. Pass: toast/snackbar "Paired." and the colleague shows as paired; when not connected: the sentence "Flash can pair with a colleague only while you are connected to them. Try again when they are nearby." Source: ADR-164 + UI-058. Status: TODO

- **HUBT-34** Bottom bar on the Hub. Setup: an enrolled phone. Steps: open Hub, open People, Org, News and back. Pass: the bottom bar is visible on every Hub screen that is a tab root and returns after scrolling stops or reverses; Hub is highlighted. Source: ERROR-409. Status: TODO

- **HUBT-35** Hub visual refresh (docs/ui/flash-hub-tab.md "Visual refresh"). Setup: an enrolled phone as a plain member, then as an administrator, light and dark theme, font scale 130 %. Pass: overview card readable (name, counts, role chip, connected dot); segments show icons and counts and still scroll; News shows the one-sentence explanation for a member and the "Share an update" row for an admin; posting works; unread card has the accent edge; nothing is cut off at 360 dp width. Source: owner report 2026-10-15. Status: TODO

- **ANN-12** Console post reaches the phone (ERROR-410). Setup: demo hub rebuilt and restarted, phone enrolled, app updated. Steps: post one company announcement and one for the phone's department on the console, open Hub > News, pull to refresh. Pass: both appear (and the unread badge on the tab counts them); posting another on the console shows up within seconds while the app is open (relay hint) or after a pull to refresh. Status: TODO

- **ANN-13** Announcements arrive without a manual refresh (ERROR-411). Setup: phone enrolled, app updated, demo hub running. Steps: (a) close the app (or switch the phone off Wi-Fi), post a company announcement on the console, reopen the app and open Hub > News without pulling to refresh; (b) with the app open on Hub > News and connected, post another on the console; (c) leave Hub, post a third, return to the Hub tab. Pass: (a) the announcement is there within a few seconds of the connection coming up or the tab opening; (b) it appears within seconds with no gesture; (c) it is there on return and the unread badge counted it. Log line to look for: `HUB_UI` refresh on connect; no `Malformed feed` failure. Source: ERROR-411. Status: TODO

- **ANN-14** Retention retirement reaches a phone (FIX-2, ERROR-740). Setup: a hub with `announcementRetentionDays` set small (e.g. 1) in the console Settings view; a phone that has already synced an announcement older than that window. Steps: let the daily purge run (or trigger it), then bring the phone online / pull to refresh on Hub > News. Pass: the old announcement disappears from News after the delta sync (its retirement carries a fresh `seq` tombstone) instead of lingering for ever; an announcement past its own expiry also disappears; an announcement inside the window stays. Source: FIX-2, ERROR-740, `docs/audit/2026-10-19-server-hub-end-to-end-review.md`. Status: TODO

- **ANN-15** Announcement read/pin routes are rate-limited per device (FIX-3, ERROR-740). Setup: enrolled phone, hub. Steps: in a burst, issue 61 `GET /api/v1/announcements/{id}` and 6 `POST /api/v1/announcements/{id}/pin` (script, or rapid taps). Pass: single-item reads answer `429 ERR_RATE_LIMIT` with a `Retry-After` header after the burst of 60; pin actions after 5; the budget is per device (a second enrolled device is unaffected); the app surfaces the friendly "too many requests" sentence rather than a generic failure. Source: FIX-3, ERROR-740. Status: TODO

- **HUBT-36** Bottom bar stays on Transfers (ERROR-412). Setup: an enrolled phone (Hub tab visible). Steps: Chats > the Transfers icon in the top bar; look at the bottom; tap the highlighted Chats tab; open Transfers again and tap Hub. Pass: the bottom bar is visible on Transfers with Chats highlighted; tapping Chats returns to the chat list (not a scroll); tapping Hub opens the Hub; scrolling the Transfers list fast hides the bar and a fast upward flick brings it back. Status: TODO
- **HUBT-37** A paused transfer shows in the indicator (ADR-160, owner 2026-10-16). Setup: an enrolled phone or PC with a running transfer. Steps: pause it; look at the Transfers icon in the chat-list top bar; resume; finish or cancel it. Pass: the badge keeps counting the paused transfer (1), and disappears only after it completes, fails or is cancelled. Status: TODO
- **ORGPAIR-04** A colleague chat pairs after both sides wrote (ADR-174). Setup: two enrolled phones, same organisation, same Wi-Fi, NOT paired. Steps: on A open Hub > People > B > Message and send "hi"; look at B's Contacts (A must NOT be paired yet); on B reply; then turn the hub off (or the router's internet) and keep chatting. Pass: after B's reply both phones list the other as paired (probe `org.pair.auto` in the log of both, no pairing dialog); chat continues without the hub; before the reply nothing was paired; an unpaired colleague who only sent you a message stays unpaired. Also try replying while only the hub path is up: expected "no pairing yet", and pairing on the next message once on the same LAN. Status: TODO
- **PANE-01** Desktop divider between the chat list and the conversation is draggable (ADR-176). Setup: the PC app at 1400 dp width or wider, a conversation open. Steps: hover the divider (resize cursor); drag it left and right; try to drag past both ends; double click it; drag again, close and reopen the app; Tab to the divider and press Left / Right; resize the window to about 900 dp. Pass: the list width follows the mouse within 280..720 dp, the conversation never gets squeezed below roughly 360 dp, double click returns to the automatic width, the width is restored after a restart, the arrow keys move it in 24 dp steps, nothing clips at 900 dp. Status: TODO

<!-- folded 2026-10-16 from logs/streams/R-move/backlog-additions.md (integration of agent/R-move); the fragment stays as the full record -->

# Test Backlog Additions — Stream R-move

The following tests require physical hardware (Android phones, Bluetooth/USB KISS TNCs, transceivers) or real serial hardware and cannot be verified in an automated CI/mock environment. Per stream guidelines, these are recorded with `Status: TODO`. No code in this stream has been marked "device-verified".

---

## RADMOVE-01 — Desktop Serial Port Enumeration with Real Hardware

### Area
Hardware Radio / Desktop Serial Catalog (`:core:radio` / `:desktop`)

### Setup
- Windows 10/11 desktop machine.
- Physical USB-to-UART / serial adapter (e.g. CP2102, FTDI, or CH340) or paired Bluetooth SPP TNC (e.g. VR-N76 / Mobilinkd TNC3/4).
- Device connected to USB or paired in Windows Bluetooth settings, assigned a COM port (e.g. `COM16`).

### Steps
1. Execute `tools\flash-gradle.cmd :desktop:radioLinkTestCli -PradioArgs="--list"`.
2. Inspect stdout output table for detected serial and Bluetooth ports.

### Pass
- The CLI lists the physical COM port with its port description (e.g. `COM16\tOTHER\tSPP Dev` or `USB-to-UART Bridge`).
- Exit code is 0.
- No serial port is opened or held in an exclusive lock during enumeration.

### Source
Plan R §4.4, prompt Task 2.g.

### Status
TODO

---

## RADMOVE-02 — Android RFCOMM Socket Connection to Physical Radio

### Area
Hardware Radio / Android Bluetooth Catalog (`:core:radio` / `:app`)

### Setup
- Android device running Android 12+ (API 31+) with Bluetooth enabled and `BLUETOOTH_CONNECT` permission granted.
- Physical handheld radio with built-in Bluetooth KISS TNC (e.g. VERO VR-N76, BTECH UV-Pro).
- Radio paired in Android OS Settings.

### Steps
1. Open Flash app on Android device.
2. Navigate to Radio settings / gateway.
3. Initiate connection to the paired radio.
4. Verify logcat for `BluetoothSocket.connect()` completion.

### Pass
- Logcat shows RFCOMM connection established over SPP UUID `00001101-0000-1000-8000-00805F9B34FB`.
- State transitions to `Connected`.
- Zero unhandled `SecurityException` or socket timeout exceptions.

### Source
Plan R §3, §4.1 (`AndroidBluetoothCatalog.kt`).

### Status
TODO

---

## RADMOVE-03 — Over-the-Air / Loopback KISS Frame Exchange with Physical TNC

### Area
Hardware Radio / Framing & TNC Driver (`:core:radio`)

### Setup
- Two physical KISS TNCs (or one TNC connected to a dummy load or attenuated RF channel).
- Radio link configured on authorized amateur frequency with legal power and callsign.

### Steps
1. Establish link between Flash and physical TNC.
2. Send a single diagnostic test frame with explicit user authorization.
3. Observe raw bytes exchanged on the serial/Bluetooth stream.

### Pass
- TNC responds with KISS data frame or acknowledgment.
- Received frames are framed by `0xC0` (FEND), escape characters `0xDB 0xDC`/`0xDD` are decoded transparently by `KissFrameCodec`.
- CRC-16 (or frame checksum) validates 100%.

### Source
Plan R §3, `KissTncDriver.kt`, `KissFrameCodec.kt`.

### Status
TODO

---

## RADCONL-01 — End-to-End Auto-Detect Flow with Single Paired Radio

### Area
Hardware Radio / Connect State Machine (`:core:radio.connect`)

### Setup
- Android phone or Windows desktop with exactly ONE paired radio (e.g. "VR-N76").
- Gateway switch initially in `Off` state.

### Steps
1. Toggle Radio Gateway switch ON.
2. Complete first-run checklist (e.g. amateur license acknowledgment, battery check).
3. Observe candidate detection.

### Pass
- Because exactly one known radio matches, state machine transitions to `ConfirmCandidate` displaying "VR-N76".
- State machine does NOT open the link or transmit any data prior to user confirmation (Rule 3 & Rule 4).
- Upon user tapping "Connect", link opens and transitions to `Connected`.
- Radio identity (Bluetooth hardware address) is persisted to `RememberedRadioStore`.

### Source
Plan R §6, `RadioConnectStateMachine.kt`, `RadioCandidateRanker.kt`.

### Status
TODO

---

## RADCONL-02 — Ambiguous Candidate Resolution (Multiple Radios Paired)

### Area
Hardware Radio / Candidate Ranker (`:core:radio.connect`)

### Setup
- Physical device with two or more paired radio candidates (e.g. "VR-N76" and "UV-Pro", or multiple Bluetooth serial devices).

### Steps
1. Toggle Radio Gateway switch ON.
2. Complete checklist.
3. Trigger paired device detection.

### Pass
- Auto-detect returns `null` (ambiguous).
- State machine transitions to `ChooseFromList` displaying ranked candidates (known radios at top, serial-capable second, other last).
- User explicitly selects desired radio from list.
- Only the selected radio is connected.

### Source
Plan R §6, `RadioCandidateRanker.kt`.

### Status
TODO

---

## RADCONL-03 — Remembered Radio Reconnect on App Startup

### Area
Hardware Radio / Persistence & Reconnect (`:core:radio.connect`)

### Setup
- Previously paired and connected radio saved in `RememberedRadioStore`.
- Radio powered on and within Bluetooth range.

### Steps
1. Restart Flash app with Radio Gateway switch ON.

### Pass
- State machine bypasses the discovery checklist and immediately initiates `Connecting` to the remembered Bluetooth hardware address (never COM port name).
- On link established, transitions to `Connected`.
- Zero scanning or device picker prompts shown.

### Source
Plan R §6 (Reconnecting flow).

### Status
TODO

---

## RADCONL-04 — Security Profile M Authorization Modal Enforcement

### Area
Hardware Radio / Security Authorisation Gate (`:core:radio.connect`, Plan R §8)

### Setup
- Device connected to radio gateway.
- Security settings in UI.

### Steps
1. View available radio transmission security profiles.
2. Attempt to select Profile M (Encrypted, AES-256-GCM).
3. Observe authorization gate modal prompting for operator callsign/authorization date.
4. Reject or dismiss modal without confirmation; attempt to send message.
5. Re-open modal, enter valid operator confirmation with current timestamp; confirm.

### Pass
- In step 2 & 4: Profile M is disallowed; radio strictly transmits in Profile A (Plaintext signed).
- In step 5: Authorization confirmation is recorded with positive epoch timestamp (`confirmedAtEpochMs > 0`). Profile M is unlocked and selectable.

### Source
Plan R §8, `RadioAuthorisationGate.kt`.

### Status
TODO

---

## RADCONL-05 — Radio Link Lost & Recovery Flow

### Area
Hardware Radio / Connection State Machine (`:core:radio.connect`)

### Setup
- Active link connected to physical radio.

### Steps
1. Power off radio or walk out of Bluetooth range.
2. Observe state machine transition.
3. Inspect displayed error message and next step.
4. Power radio back on and tap Retry.

### Pass
- State transitions to `Failed(LINK_LOST)`.
- UI displays: "Bluetooth connection to radio was lost." with next step: "Ensure the radio is powered on, in range, and tap Retry."
- Tapping Retry transitions to `Connecting` and re-establishes link without requiring re-pairing.

### Source
Plan R §6 (Failure reasons and next steps), `RadioConnectStateMachine.kt`.

### Status
TODO

<!-- folded 2026-10-16 from logs/streams/R-spike/backlog-additions.md (integration of agent/R-spike); the fragment stays as the full record -->

# Stream R-spike Test Backlog Additions

Test cases owed for hardware verification on devices (per AGENTS.md §35 and `docs/plans/RADIO-GATEWAY-PLAN.md` §11).

---

### BT-R11 — Bluetooth Hardware Discovery, Pairing, and COM Port Mapping Spike (Plan R1a)
- **Setup:** VR-N76 radio powered on, KISS TNC enabled in General Settings, tuned to legal frequency or dummy load. Windows 11 PC with Bluetooth enabled; Android test phone with Bluetooth enabled.
- **Steps:** Follow `logs/streams/R-spike/runbook-BT-R11.md`:
  1. Run `:desktop:radioSpike` in read-only mode; verify port-to-MAC mapping in JSON.
  2. Run `:desktop:radioSpike --active --i-am-the-owner-and-the-radio-is-on`; perform active inquiry scan, in-app pairing, and SPP service enablement.
  3. Launch `RadioSpikeActivity` on Android; grant Nearby devices permissions at point of use.
  4. Perform 12s active discovery scan with `neverForLocation`; verify VR-N76 appears with Rank 1 badge.
  5. Tap "Pair" in `RadioSpikeActivity`; observe OS pairing dialog, verify transition to `BOND_BONDED` and SPP service UUID listing.
- **Pass:** The five questions in `runbook-BT-R11.md` results table are answered with empirical evidence; default PIN recorded.
- **Source:** `docs/plans/RADIO-GATEWAY-PLAN.md` §10 (Phase R1a), §11 table row `BT-R11`.
- **Status:** PASSED (2026-10-16 by owner runbook execution on PC and Android test phone)

### RADSPK-01 — Windows Virtual COM Port Mapping via BTHENUM Registry
- **Setup:** Windows 11 PC with at least one Bluetooth serial device paired (e.g. VR-N76).
- **Steps:** Run `tools\flash-gradle.cmd :desktop:radioSpike -PradioArgs="--json"`.
- **Pass:**
  - Standard Serial over Bluetooth ports (e.g. `COM16`) map to remote Bluetooth address via `REGISTRY_BTHENUM`.
  - Incoming listener ports (e.g. `COM7`, `COM15`) are identified as incoming listeners (`000000000000`).
  - Output report masks all MAC addresses to preserve only the last 3 bytes (`**:**:**:XX:XX:XX`).
- **Source:** Task 2, ADR-182, BT-R11 Q5.
- **Status:** PASSED (2026-10-16 on Windows 11 host)

### RADSPK-02 — Windows Active Inquiry Discovery via Win32 JNA API
- **Setup:** Windows 11 PC, VR-N76 powered on in discoverable state.
- **Steps:** Run `tools\flash-gradle.cmd :desktop:radioSpike -PradioArgs="--active --i-am-the-owner-and-the-radio-is-on"`. Press ENTER at Step 1 prompt.
- **Pass:**
  - Win32 `BluetoothFindFirstDevice` with `fIssueInquiry=1` discovers VR-N76 within 5.12 seconds.
  - The radio is classified as Category `RADIO` and ranked at index 0.
- **Source:** Task 2, ADR-182, BT-R11 Q1.
- **Status:** PASSED (2026-10-16 on Windows 11 host with physical VR-N76)

### RADSPK-03 — Windows In-App Pairing & Virtual COM Port Creation via JNA
- **Setup:** Windows 11 PC, VR-N76 unpaired from Windows.
- **Steps:** Run active `:desktop:radioSpike`, select discovered radio index, confirm authentication prompt, confirm SPP service enablement prompt.
- **Pass:**
  - `BluetoothAuthenticateDevice` returns `Success`.
  - `BluetoothSetServiceState` with SPP GUID `{00001101-0000-1000-8000-00805F9B34FB}` returns `Success`.
  - Windows assigns a new virtual COM port (e.g. `COM16`) visible in the final port list.
- **Source:** Task 2, ADR-182, BT-R11 Q2 & Q3.
- **Status:** PASSED (2026-10-16 on Windows 11 host with physical VR-N76)

### RADSPK-04 — Android Discovery Scan with `neverForLocation`
- **Setup:** Physical Android test phone (Android 12+), VR-N76 powered on in discoverable mode.
- **Steps:**
  1. Open `RadioSpikeActivity`.
  2. Tap "Permissions"; confirm only "Nearby devices" permission is requested (no location dialog).
  3. Tap "Scan Radios".
- **Pass:**
  - VR-N76 appears in discovered devices list with Rank 1 `[RADIO]` badge and masked address.
  - Signal RSSI is displayed.
  - Radio is not dropped/filtered by OS location filter.
- **Source:** Task 3, ADR-183, BT-R11 Q4.
- **Status:** PASSED (2026-10-16 on Android phone, Screenshot_20261016-134640.jpg)

### RADSPK-05 — Android In-App Pairing via `BluetoothDevice.createBond()`
- **Setup:** Android test phone, VR-N76 discovered in `RadioSpikeActivity` but unbonded.
- **Steps:** Tap "Pair" button next to VR-N76 in discovered list. Follow system PIN prompt if requested.
- **Pass:**
  - Status card displays `"Pairing: In progress with VR-N76..."` followed by `"Pairing: Successfully paired with VR-N76."`.
  - The radio moves to Bonded Devices section and displays SPP UUID `00001101-0000-1000-8000-00805F9B34FB [SPP]`.
- **Source:** Task 3, ADR-183, BT-R11 Q4.
- **Status:** PASSED (2026-10-16 on Android phone, Screenshot_20261016-134640.jpg)

### RADSPK-06 — Android Discovery Lifecycle Cancellation
- **Setup:** Android test phone running `RadioSpikeActivity`.
- **Steps:**
  1. Tap "Scan Radios" and verify 12-second countdown timer decrements. Allow to reach 0; verify scan completes and status shows "Completed".
  2. Tap "Scan Radios" again and immediately press Home/Back button to exit screen.
- **Pass:**
  - `BluetoothAdapter.isDiscovering` becomes false immediately.
  - Logcat shows `"Stopped: scan aborted and receivers unregistered on leaving screen"`.
  - No background scan leakage.
- **Source:** Task 3, AGENTS.md §21.
- **Status:** PASSED (2026-10-16 on Android phone, adb logcat verified)

<!-- folded 2026-10-16 from logs/streams/R-link/backlog-additions.md (integration of agent/R-link, with integrator corrections); the fragment stays as the full record -->

# Backlog Additions — Stream R-link

All device tests owed on physical hardware for Phase R1 & R2 (`runbook-R1-R2.md`).

### RADLNK-D01 — Windows Physical Radio Cold Start & Checklist
- **Setup:** Windows 11 PC, VR-N76 powered off. Flash Desktop launched.
- **Steps:** Navigate to Settings -> Radio Gateway, toggle switch ON.
- **Pass:** Checklist screen appears; serial COM port is NOT opened by Flash.
- **Source:** Plan R §6 Step 1; `runbook-R1-R2.md` Step W1.
- **Status:** TODO

### RADLNK-D02 — Windows Physical Radio Rule 3 Confirmation Gate
- **Setup:** Windows 11 PC, VR-N76 paired in Windows, KISS TNC enabled in radio menu.
- **Steps:** Acknowledge checklist; observe proposed candidate.
- **Pass:** VR-N76 displayed with "Confirm" prompt; port is NOT opened until confirmed.
- **Source:** Plan R §6 Rule 3; `runbook-R1-R2.md` Step W2.
- **Status:** TODO

### RADLNK-D03 — Windows Physical Radio Dynamic Registry COM Mapping
- **Setup:** Windows 11 PC, VR-N76 connected. Port renumbered in Device Manager or re-paired.
- **Steps:** Confirm connection in Flash Desktop.
- **Pass:** Flash interrogates `HKLM\SYSTEM\CurrentControlSet\Enum\BTHENUM` and connects to the new virtual COM port.
- **Source:** Plan R §6 (Windows); ADR-182; `runbook-R1-R2.md` Step W3.
- **Status:** TODO

### RADLNK-D04 — Windows Physical Radio Power-Cycle Auto-Recovery
- **Setup:** Connected to VR-N76.
- **Steps:** Turn radio power OFF; observe status change to reconnecting; turn radio back ON; wait 10s.
- **Pass:** Flash reconnects automatically; status returns to "Connected to VR-N76".
- **Source:** Plan R §6 Reconnecting; `runbook-R1-R2.md` Step W4.
- **Status:** TODO

### RADLNK-D05 — Windows Physical Radio Reconnect Retry Limit & Reconnect Button
- **Setup:** Connected to VR-N76.
- **Steps:** Turn radio power OFF and leave off past 5 exponential backoff attempts.
- **Pass:** Retries cease; UI displays "Reconnect" action button.
- **Source:** Plan R §6 Reconnecting; `runbook-R1-R2.md` Step W5.
- **Status:** TODO

### RADLNK-D06 — Windows test message gates, then one real transmit (THIS TRANSMITS)
- **Setup:** Connected to VR-N76 over physical Bluetooth serial port; legal frequency and Profile A (amateur band: never Profile M).
- **Steps:** (1) without authorisation, request a test message with the warning confirmed; (2) with authorisation, request without confirming; (3) confirm and send.
- **Pass:** (1) and (2) do not key the radio (probe `radio.tx.test_message result=NOT_AUTHORISED` / `NOT_CONFIRMED`); (3) keys once (`result=SENT`).
- **Source:** Plan R §6 Step 6 & §8; `runbook-R1-R2.md` Step W6.
- **Status:** TODO

### RADLNK-D07 — Android Physical Radio Nearby Devices Permission at Point of Use
- **Setup:** Android 12+ phone, Flash app without Bluetooth permissions.
- **Steps:** Toggle Radio Gateway switch ON -> tap Permissions.
- **Pass:** System dialog prompts for "Nearby devices" only; NO location prompt.
- **Source:** Plan R §6 Android permissions; `runbook-R1-R2.md` Step M1.
- **Status:** TODO

### RADLNK-D08 — Android Physical Radio In-App Discovery & Bonding
- **Setup:** Android phone, VR-N76 unpaired and in discoverable state.
- **Steps:** Tap "Scan Radios" -> tap "Pair" on discovered VR-N76 candidate.
- **Pass:** Radio discovered with 12s countdown; in-app bonding succeeds without opening system settings.
- **Source:** Plan R §6 Android discovery; `runbook-R1-R2.md` Step M2.
- **Status:** TODO

### RADLNK-D09 — Android Physical Radio FGS `connectedDevice` Notification Lifecycle
- **Setup:** Android phone connected to VR-N76.
- **Steps:** Background Flash app; observe system notification shade.
- **Pass:** Ongoing `connectedDevice` notification displayed; process survives backgrounding.
- **Source:** Plan R §4 & §6; `runbook-R1-R2.md` Step M3.
- **Status:** TODO

### RADLNK-D10 — Android Physical Radio Switch Off Cleanup
- **Setup:** Android phone with active RadioLinkService.
- **Steps:** Open Flash and toggle Radio Gateway switch OFF.
- **Pass:** `RadioLinkService` stops immediately; notification dismissed; RFCOMM link cleanly closed.
- **Source:** Plan R §6 Rule 3 & §4; `runbook-R1-R2.md` Step M4.
- **Status:** TODO

<!-- folded 2026-10-16 from logs/streams/R-ui/backlog-additions.md (integration of agent/R-ui, with integrator corrections); the fragment stays as the full record -->

# Test Backlog Additions — Stream R-ui

Reserved Test Prefix: `RADUI-`

Every test here is owed on real hardware or devices. None of them may be marked PASS by an automated agent.
Status values: `TODO` -> `PASS` / `FAIL (ERROR-NNN)` / `BLOCKED (why)` / `OBSOLETE (why)`.

---

### RADUI-01 — Radio gateway appearance and layout on Android phone (portrait & landscape)
- **Setup:** Android phone (Pixel, Samsung, BelFone, etc.). Open Flash -> Settings -> Radio gateway (beta).
- **Steps:**
  1. Inspect the single-column layout in portrait orientation.
  2. Verify touch targets on all interactive elements (switches, buttons, radio list items) are at least 48x48dp.
  3. Verify typography hierarchy (title, headings, badges, caption texts) against FlashTheme tokens.
  4. Rotate the device to landscape orientation and verify scroll behaviour and card margins.
- **Pass:** Single column fits cleanly without horizontal scrolling or text clipping; touch targets meet minimum 48dp; rotation maintains scroll position and does not clip cards.
- **Status:** TODO

### RADUI-02 — Radio gateway two-pane adaptive layout on Desktop (wide vs narrow window)
- **Setup:** Desktop host run (`tools\flash-gradle.cmd radioGatewayDemo` or portable build `--radio-demo`).
- **Steps:**
  1. Launch the standalone Radio Gateway demo window on Windows.
  2. Maximize or widen the window beyond 840dp width. Verify the two-column layout: left column contains Master Switch, Status, Candidates/Remembered, Checklist, and Discovered Devices; right column contains Security Profiles, Operating Modes, and Diagnostics.
  3. Confirm the content width is constrained to `widthIn(max = 1100.dp)` centered horizontally.
  4. Dynamically resize the window width below 840dp (e.g. 500dp). Verify the transition to single-column layout.
- **Pass:** Smooth adaptive breakpoint at 840dp; two-column layout remains balanced and readable; no text overflow or layout snapping glitches.
- **Status:** TODO

### RADUI-03 — Android TalkBack accessibility navigation and state announcements
- **Setup:** Android phone with Google TalkBack screen reader enabled.
- **Steps:**
  1. Navigate into Flash Settings -> Radio gateway (beta).
  2. Swipe right sequentially to traverse all focusable elements.
  3. Verify semantic descriptions: "Navigate back, button", "Radio gateway master switch, switch, off/on", "Connection status: Disconnected. Check power and KISS TNC", "Profile M (Military / Enterprise), Recommended, Protected", "Operating Mode: Direct peer-to-peer messaging".
  4. Double-tap to activate elements (e.g. toggle master switch, select profiles, trigger scan).
- **Pass:** TalkBack announces clear, descriptive text from `FlashRadioCopy` for every node; no "unlabelled button" or raw variable dumps; state changes announce updated state descriptions immediately.
- **Status:** TODO

### RADUI-04 — Desktop keyboard navigation, focus indicators, and key triggers
- **Setup:** Desktop host demo on Windows PC.
- **Steps:**
  1. Open Radio Gateway screen without mouse interaction.
  2. Use `Tab` and `Shift+Tab` to move focus through all interactive cards, switches, buttons, and radio groups.
  3. Verify focus outlines are clearly visible against surface backgrounds.
  4. Press `Space` or `Enter` to activate the focused control (e.g. toggle switch, expand authorization dialog, start scan).
  5. Press `Escape` or navigate to Back button to dismiss dialogs or navigate back.
- **Pass:** Focus order follows logical top-to-bottom, left-to-right reading order; all controls are operable without mouse; Esc cleanly dismisses modals.
- **Status:** TODO

### RADUI-05 — High font scale (200% system font size / display scaling)
- **Setup:** Android device and Desktop OS set to 200% font size / display scale.
- **Steps:**
  1. Open Radio Gateway screen.
  2. Inspect text inside cards, especially status chips, security profile descriptions, checklist items, and warning modals.
  3. Verify multi-line wrapping and button heights.
- **Pass:** No text truncation, ellipsis overflow on critical instructions, or overlapping lines; modal dialog action buttons stack vertically if horizontal width is constrained.
- **Status:** TODO

### RADUI-06 — Dark mode and high-contrast color validation
- **Setup:** Switch device OS between Dark Theme and Light Theme.
- **Steps:**
  1. Inspect Radio Gateway screen in both light and dark themes.
  2. Verify contrast of status indicators (green connected dot, amber connecting dot, red failure dot).
  3. Verify contrast of Profile M recommendation badge and active selection borders.
- **Pass:** All body text meets WCAG AA contrast (minimum 4.5:1); heading and UI components meet 3:1 contrast; colors respect FlashTheme tokens with zero hardcoded palette values.
- **Status:** TODO

### RADUI-07 — Reduce motion accessibility setting adherence
- **Setup:** Enable "Remove animations" / "Reduce motion" in Android or Windows system accessibility settings.
- **Steps:**
  1. Toggle Radio Gateway master switch.
  2. Trigger discovery scan and observe progress indicators.
  3. Open and close the Security Authorisation dialog and Test Transmit Warning dialog.
- **Pass:** No distracting pulse or bouncing animations; modal dialogs appear/disappear instantly or via subtle opacity fade without spatial movement.
- **Status:** TODO

### RADUI-08 — Real radio pairing and TNC connection runbook (Owner hardware test)
- **Setup:** Real physical radio (e.g. Quansheng UV-K5 / UV-K6 with KISS TNC firmware, or Mobilinkd TNC3/TNC4) paired or discoverable via Bluetooth. Android phone with Bluetooth enabled.
- **Steps:**
  1. In the radio menu, enable KISS TNC mode: `Menu -> General Settings -> KISS TNC -> Enable`.
  2. Open Flash -> Settings -> Radio gateway (beta).
  3. Switch the Master Switch to ON.
  4. Verify the candidate card displays the detected radio name, or tap "Find nearby radios" if scanning.
  5. Tap "Pair" on the detected radio.
  6. Observe status row transition: `Scanning...` -> `Connecting to <radio>...` -> `Connected: Ready to transmit and receive`.
  7. Turn off the radio: verify status transitions to `Disconnected: Connection lost. Reconnecting...` or failure notice.
  8. Turn the radio back on: verify automatic reconnection without app restart.
- **Pass:** Radio successfully connects via Bluetooth SPP / RFCOMM; status card reflects active connection; reconnect works reliably without orphan connections.
- **Status:** TODO

### RADUI-09 — Encrypted Profile M authorisation confirmation and enforcement
- **Setup:** Flash on Android or Desktop connected to Radio Gateway screen.
- **Steps:**
  1. With Master Switch ON, inspect Security profile section. Verify Profile A (Plaintext) is default, and Profile M (Encrypted) shows "Authorisation required" badge.
  2. Tap Profile M. Verify one-time Authorisation Dialog appears explaining regulatory requirements (e.g. authorization to transmit encrypted payloads on the assigned frequency).
  3. Tap "Cancel" or click outside: verify Profile M is NOT selected; Profile A remains selected.
  4. Tap Profile M again, read the text, and tap "Confirm Authorisation".
  5. Verify Profile M is now selected, badge updates to "Active", and the state persists.
- **Pass:** Profile M cannot be selected without explicit user confirmation of legal authorization; once confirmed, Profile M becomes the active primary profile.
- **Status:** TODO

### RADUI-10 — Test transmission warning dialog and transmit action
- **Setup:** Radio connected in KISS TNC mode with antenna attached to a dummy load or authorised frequency.
- **Steps:**
  1. In the Diagnostics card, observe "Send test frame" button is enabled only when radio status is Connected.
  2. Tap "Send test frame".
  3. Verify warning dialog appears: "The radio will transmit on the current frequency. Ensure your antenna is connected and frequency is clear."
  4. Tap "Cancel": verify no transmission is triggered.
  5. Tap "Send test frame", then tap "Transmit now".
  6. Verify button shows transmitting state, followed by "Test frame sent successfully".
- **Pass:** Explicit confirmation is required before any RF transmission; button disables during transit to prevent double-transmission; success message confirms transmission completion.
- **Status:** TODO

## Radio gateway host wiring (stream R-wire, 2026-10-16)

All TODO until the owner has the radios; D03 transmits (owner only). D04 contains an adb step the owner runs.

### RADWIRE-D01 - Complete Gateway Lifecycle on Android Phone with VR-N76
- **Setup:** Android test device (Pixel / Samsung / Belfone) with Bluetooth ON. Physical Vero Telecom VR-N76 turned on, battery >50%, KISS TNC enabled in radio menu (Menu -> KISS TNC -> ON). Radio paired or unpaired in phone Bluetooth settings.
- **Steps:**
  1. Open Flash app -> Settings -> Radio Gateway.
  2. Toggle master switch ON. If prompted for Nearby devices permission (Android 12+), tap Allow.
  3. Verify checklist card is displayed. Tap "Scan for radios" (or acknowledge checklist).
  4. Observe VR-N76 auto-detected or listed in scan results with Bluetooth address and category `KNOWN_RADIO`.
  5. Tap "Use this radio" / Confirm. If unpaired, accept pairing dialog (PIN 1234 or auto SSP).
  6. Observe state transitions: `CONNECTING` -> `CONNECTED`. Status line displays "Connected to VR-N76".
  7. Verify ONE persistent foreground notification is posted: title "Radio Gateway Active", text "Connected to VR-N76" (`adb shell dumpsys notification` shows a single entry for channel `flash_radio_gateway_channel`).
  8. Toggle master switch OFF. Observe disconnect, notification dismissed, state transitions to OFF.
  9. Force-stop Flash app (`am force-stop` or swipe away from Recents). Reopen Flash.
  10. Verify Radio Gateway switch is OFF at boot; no background service or Bluetooth connection is opened.
- **Pass:** Gateway connects to VR-N76 over SPP/RFCOMM, shows honest connected status and notification, disconnects cleanly, and does not wake at boot while OFF.
- **Source:** Plan R §6 & §7, Task 2 & Task 6.
- **Status:** TODO

### RADWIRE-D02 - Complete Gateway Lifecycle on Windows Desktop with VR-N76
- **Setup:** Windows 10/11 PC with Bluetooth adapter. VR-N76 radio turned on, KISS TNC enabled. Radio paired in Windows Settings (`ms-settings:bluetooth`).
- **Steps:**
  1. Launch Flash Desktop app -> Settings -> Radio Gateway.
  2. Toggle master switch ON.
  3. Observe auto-detect finding the paired VR-N76 peripheral with resolved outgoing SPP COM port (e.g. COM16).
  4. Tap "Confirm" to connect.
  5. Observe state transition to `CONNECTED`. Status displays "Connected to VR-N76" with active COM port and zero failure reasons.
  6. Toggle master switch OFF. Observe clean serial port closure, state transitions to OFF.
  7. Close Flash Desktop app completely. Inspect Task Manager to ensure no zombie background processes.
  8. Reopen Flash Desktop app. Verify radio gateway remains OFF and COM port is not opened.
- **Pass:** Desktop connects to VR-N76 over Win32 dynamic COM port, shows connected status, closes cleanly without port lock, and remains OFF on restart.
- **Source:** Plan R §6, Task 3 & Task 6.
- **Status:** TODO

### RADWIRE-D03 - Send Test Message RF Transmission with Regulatory Warning
- **Setup (THIS TRANSMITS; owner only, never an agent):** Phone or PC connected to VR-N76 on a frequency you are licensed for, ideally into a dummy load. An external HT or SDR monitor tuned to the frequency. ERROR-684 is fixed in code: the frame's source is the callsign you enter in the authorisation dialog (no more `NOCALL`).
- **Steps:**
  1. Open Radio Gateway screen when connected to VR-N76.
  2. Confirm the regulatory authorisation dialog: enter your callsign, switch on the statement, tap Confirm.
  3. In Diagnostics card, tap "Send test message".
  4. Observe the transmit warning dialog (it says the test message will key the transmitter and to connect an antenna or 50-ohm dummy load).
  5. Tap its transmit button. Cancelling must send nothing.
  6. Observe radio PTT LED turns red (transmitting) for ~200ms.
  7. Verify the Diagnostics card reports the test message as sent (success state). No TX counter is promised.
  8. Verify receiving SDR / HT hears AX.25 UI frame packet burst.
- **Pass:** Test message transmits RF only after explicit user confirmation, the UI shows success, and the monitor hears one short AX.25 UI frame (destination FLASH, source = the callsign you entered, text `FLASH TEST DE RADIO`). Log shows `PROBE radio.tx.test_message result=SENT`.
- **Source:** Plan R §8 (Task 6, Rule 4).
- **Status:** TODO

### RADWIRE-D04 - Remembered Radio Preserved Across Upgrade Install (adb install -r)
- **Setup (the owner runs the adb step; an agent must not touch the phone):** Android phone with Flash app installed and paired/connected to VR-N76. Radio is remembered in `flash_radio_settings`.
- **Steps:**
  1. Confirm VR-N76 is remembered in Flash app.
  2. Build update APK: `./gradlew :app:assembleDebug` or use existing build.
  3. Perform upgrade install preserving app data: `adb install -r app-universal-debug.apk` (or the matching
     `app-<abi>-debug.apk`; the ABI splits replaced `app-debug.apk`, ADR-243 - a leftover from an older build is stale).
  4. Launch Flash app.
  5. Navigate to Settings -> Radio Gateway.
- **Pass:** `rememberedRadioName` ("VR-N76") and `rememberedRadioAddress` are retained across the upgrade without re-pairing or re-scanning.
- **Source:** Task 6, Plan R §6.
- **Status:** TODO

### RADWIRE-D05 - Profile M Tactical Encryption Authorization Enforcement on Hardware
- **Setup:** Phone or PC connected to VR-N76.
- **Steps:**
  1. Open Radio Gateway screen.
  2. Without confirming regulatory authorization, attempt to select "Profile M (Encrypted)".
  3. Verify selection is refused or prompts the authorization dialog.
  4. Confirm the authorisation dialog (single confirmation; no callsign entry exists).
  5. Select Profile M. Verify Profile M is now active.
  6. Power cycle the radio. Verify radio reconnects with Profile M active.
- **Pass:** Profile M cannot be selected without prior authorization confirmation, and authorization persists across radio disconnects.
- **Source:** Plan R §8, ADR-178, Task 6.
- **Status:** TODO

### RADWIRE-D06 - The gateway survives its Activity (rotate, back out)
- **Setup:** Android phone, VR-N76 connected, gateway ON, notification "Radio Gateway Active" visible. Added by the integrator after ERROR-681.
- **Steps:**
  1. Rotate the phone twice (or change the font size so the Activity recreates). Status must stay "Connected to VR-N76" with no new pairing and no "port in use".
  2. Press Back until Flash leaves the screen (Activity destroyed, process alive). Wait 30 s. Reopen Flash: still connected.
  3. Switch the gateway OFF in Settings: the notification disappears within 2 s and `adb shell dumpsys activity services com.transfer.flash` no longer lists RadioLinkService.
  4. Switch ON again, turn the radio off: the notification text changes to the retrying sentence (one entry, not several), then disappears when retries stop.
  5. Background the app and watch `adb logcat -s RadioGateway`: no crash and no ForegroundServiceStartNotAllowedException escapes (a refusal is logged as a warning).
- **Pass:** exactly one RadioLinkService notification while connecting or connected, none otherwise; no orphaned notification after the Activity is gone; no crash.
- **Source:** ERROR-681, ERROR-682 (RadioGatewayHolder, RadioServiceTracker).
- **Status:** TODO

### RADWIRE-D07 - Callsign field in the authorisation dialog (ERROR-684)
- **Setup:** Android phone or Windows PC, Radio Gateway screen. Does not transmit unless step 6 is done.
- **Steps:**
  1. Open the authorisation dialog (select Profile M).
  2. With the callsign empty, switch on the statement: Confirm must stay disabled.
  3. Type `nocall`, then `ab`, then `w1aw-99`: each shows the red hint and Confirm stays disabled.
  4. Type `w1aw-7` (lowercase): it is shown upper-case; Confirm becomes enabled; tap it.
  5. Reopen the dialog (or the screen): the callsign `W1AW-7` is prefilled, and it survives an app restart.
  6. Optional, owner only, dummy load: run RADWIRE-D03; the monitor shows source `W1AW-7`.
- **Pass:** Confirm is enabled only with a valid callsign and the statement; the stored callsign is the normalised form; the test frame carries it.
- **Source:** ERROR-684, `RadioCallsign`, `RADWIRE-U26`/`U27`.
- **Status:** TODO

## Radio chat over KISS (stream R-chat, 2026-10-16)

All TODO; needs the radios. ERROR-703 is fixed in code (2026-10-18): the chat engine is wired to the gateway on both hosts, so BT-R05 can run. Profile M between two paired devices is the path to test; Profile A receive is not wired (see ERROR-703).

## RADCHAT-DEV01 — Companion Mode Text Chat & Cryptographic ACK Over Physical Radios (BT-R05)

### Setup
- Two physical Vero Telecom VR-N76 / BTECH UV-Pro handheld transceivers tuned to the same simplex UHF/VHF frequency with dummy loads or legal RF antennas.
- Station 1: Windows 11 Desktop running Flash with VR-N76 connected via Bluetooth SPP (virtual COM port).
- Station 2: Android phone running Flash with VR-N76 connected via Bluetooth SPP.
- Both stations paired in Flash with existing pairing keys in `FlashTrustStore`. Wi-Fi disabled on both devices (no LAN path).

### Steps
1. On Station 1, open conversation with Station 2; verify transport pill indicates Radio link.
2. Send message: `"Hello via hardware radio BT-R05"`.
3. Verify Station 1 immediately shows status `'sent by radio, waiting'`.
4. Verify Station 2 receives message and displays `"Hello via hardware radio BT-R05"`.
5. Verify Station 2 transmits cryptographic ACK frame.
6. Verify Station 1 receives ACK and transitions status to `'delivered'`.

### Pass Line
```text
PASS BT-R05: Text message arrives on Station 2; Station 1 shows 'sent by radio, waiting' then transitions to 'delivered' upon cryptographic ACK.
```

### Source
Plan R §7 / Phase R3 (`docs/plans/RADIO-GATEWAY-PLAN.md` §11).

### Status
PARTIAL->FIXED IN CODE 2026-10-28 (owner's two-radio run + both logs; **not** re-run on hardware): **Android -> desktop text
arrived** (RF, both radios, KISS, pairing keys and the desktop's receive path proven), and the desktop's ACKs arrived back
(`radio.rx.ack`, RTT 3.8-9.4 s), so the radio carries both ways. What looked like failure was two defects, both now fixed
(ERROR-869): (1) every retry was **re-encoded with a new counter**, and the receiver names an inbound text `rad-<counter>`, so
one text became **three chat rows** on the desktop — a retry now resends the identical frame and stays one message;
(2) the outbox retried at LAN speed (1.4 s, 2.6 s) while a radio ACK takes up to 9.4 s — a radio-carried message is now re-armed
after 25 s. The 10:04 silence (`radio.rx.dropped reason=SIGNED_NOT_ENABLED` on the desktop) was the phone back on **Profile A**
after its 09:56 restart: radio chat now refuses that with a sentence instead of putting unverifiable frames on the air.
**Re-run owed** (same runbook as below); voice and data did coexist, so RADVOICE-04's coexistence half is observed.
**Second run 2026-10-28 11:05-11:16:** the duplicate fix is confirmed on hardware (desktop: one `radio.rx.text
duplicate=false signed=false` and one `radio.tx.ack` per text; phone: one `radio.tx.text ... retry=false`; ACK RTT
3394/3490 ms). The desktop -> Android direction still produced **no line at all** in the desktop log, so it stays owed
as RADCHAT-DEV04.

---

## RADCHAT-DEV03 — A radio send survives a link outage (ERROR-869 round 2)

### Setup
Two stations as in RADCHAT-DEV01, both on Profile M, gateway Connected on both, Wi-Fi off.

### Steps
1. With the gateway Connected, **turn the radio off** (or unplug the COM port / walk out of Bluetooth range) and send
   one text from the phone.
2. Watch for ~1 min (the outbox retries, backing off to 60 s).
3. **Turn the radio back on**, wait for `radio.link.up`, and send nothing else.

### Pass Line
```text
PASS: while the link is down the bubble says the radio is not connected (not "failed"); turning the radio back on
delivers that same message by itself within about 25 s, with one bubble on the other station, `radio.path result=sent`
and `radio.rx.ack`. No `radio.send.fail reason=attempts_exhausted` exists any more (the cap is gone).
```
Fail: the message is marked Failed and never goes out after the link returns (the old defect), or it is transmitted
twice. Source: ERROR-869 round 2, ADR-227 amendment 2. Status: TODO

---

## RADCHAT-DEV04 — Desktop -> Android text, with the send path visible (ERROR-869)

### Setup
Both apps **rebuilt from the current tree** (the desktop binary must contain `chat.path`), two stations as in
RADCHAT-DEV01, both Profile M, Wi-Fi off on both.

### Steps
1. Desktop: open the 1:1 with the phone and send `"desktop to radio test"`.
2. Read `~/.flash/desktop.log` for the send.

### Pass Line
```text
PASS: the phone shows the text once, the desktop's bubble reaches delivered, and the desktop log has
`chat.path peer=… message=… path=radio`, `radio.tx.text peer=… segments=1 … retry=false` and `radio.tx.ack` for the
phone's ACK.
```
Interpretation if it fails: no `chat.path` at all for a message that is visibly queued means the send path never ran
(stale build, message never drained, or the UI did not send); `chat.path path=lan` with no session means the LAN sink
claimed success; `path=hub` means the hub took it; `path=radio_refused` plus `radio.send.fail reason=…` names the exact
refusal (an `authorisation` reason means the desktop is on Profile A). Source: ERROR-869 round 2. Status: TODO

---

## RADCHAT-DEV05 — The header says "Radio only" instead of Offline (ADR-228)

### Setup
Both apps **rebuilt from the current tree** (the desktop binary must contain the new presence state), two stations as in
RADCHAT-DEV01, both Profile M, gateway Connected on both, **Wi-Fi off on both**, both paired with each other.

### Steps
1. Desktop: open the 1:1 chat with the phone. **Before sending anything**, read the header.
2. Send `"header state test"`.
3. Repeat the other way round (phone opens the chat with the desktop).

### Pass Line
```text
PASS: with no Wi-Fi session and no discovery sighting, the chat header reads
"Radio only · texts go over the air" with the ring dot in the accent colour, the transport badge reads "Radio" (Bluetooth
glyph), the connection strip reads the same sentence and does not say "Searching for devices…", and the text still arrives
and reaches delivered.
```
Interpretation if it fails: header still says **Offline** means the gateway is not `CONNECTED` or the peer has no 32-byte
pairing session key on that host (`radio.path gateway=… connected=…` in the log says which); header says **Online** (no
radio wording) means discovery still sees the peer, which is correct behaviour and not a bug; the badge saying "No link"
would mean an old build. Also check that a peer with a live LAN session still reads **Connected** and the badge **LAN** —
the radio must never win over a real session.

### Source
ADR-228 (`docs/decisions.md`), `docs/ui/chat-screen.md` UI-004/UI-030, `docs/network/PRESENCE-CONNECTIONS-PLAN.md`
section "Built 2026-10-28".

### Status
TODO

---

## RADCHAT-DEV06 — The desktop's texts reach the radio when the hub cannot deliver now (ADR-229)

### Setup
Both apps **rebuilt from the current tree** (this is a send-path change, so an old desktop binary keeps the old order), two
stations as in RADCHAT-DEV01, both KISS TNC enabled and linked, **Wi-Fi off on both** so no LAN session exists. The hub may be
reachable from one side only, which is the case that exposed the defect.

### Steps
1. Desktop: `flash.db`/`desktop.log` open in a tail. Send `"desktop to phone"` from the 1:1 chat.
2. Read the desktop log for the three lines of that message (`chat.path`, `radio.path`, `radio.tx.text`).
3. Phone: confirm the text arrives and the desktop's bubble reaches **Delivered**.
4. Repeat the other way round (phone → desktop).
5. Leave the desktop open, turn the phone's radio off, and send `"phone radio off"` from the desktop. Wait 60 s.

### Pass Line
```text
PASS: with no LAN session the desktop's text takes `chat.path path=radio` (not `path=hub`), `radio.tx.text` appears, and the
phone shows it and ACKs it. `path=hub` appears only when `hub.online` counted at least one colleague, and `hub.ack kind=` then
says DELIVERED or HELD. In step 5 the first attempt is `path=radio` and about 25 s later the message is also deposited
(`hub_mailbox`) so it is not lost while the phone's radio is off.
```

Interpretation if it fails: `path=hub` with `hub.online result=read count=0` means the order fix is not in the binary (old build);
`path=hub` with `hub.online count>0` is correct behaviour — the hub really had a session for the peer, so look at the hub side, not
the radio; `radio.path result=not_reachable` now carries `policy`, `pairKey`, `gateway` and `connected`: `policy=NEVER` is the
per-chat choice, `pairKey=false` means no radio pairing key (re-pair for radio, `RADCHAT-DEV01`), and `connected=false` is the
link (ADR-354); `radio.path result=refused` is explained by the next line, `radio.send.fail reason=…`.

### Source
ADR-229 (`docs/decisions.md`), ERROR-869 round 3 (`logs/errors.md`), `docs/network/RADIO-BLUETOOTH-CHANNELS.md` §5 and §7.

### Status
TODO

---

## RADCHAT-POLICY-01 — Per-chat radio fallback and attachment refusal (2026-10-29)

### Setup
Two paired stations with the radio gateway connected on both. Use one direct chat. First leave the peer reachable by LAN or a sealed hub-file route; then turn Wi-Fi off on both and ensure the peer is radio-only.

### Steps
1. In the direct chat's details sheet, tap **Radio fallback** until it says **Never**. With Wi-Fi off, send text; then send a text from the other station.
2. Return the setting to **Automatic**. With the peer radio-only, open the attachment picker and try to attach a photo or file.
3. Restore a LAN session or a sealed hub-file route and repeat the attachment selection.

### Pass
- `Never` survives leaving and reopening the chat; the local header no longer claims `Radio only`; the outbound text remains queued without `radio.tx.text`; an inbound radio text still appears.
- In radio-only state, the picker shows **"Photos and files cannot be sent by radio"** and does not stage a file. If connectivity changes after selection, the send-time guard creates a visible failed attachment row with the same sentence.
- With LAN or a sealed hub-file route, attachment selection remains available; it is not blocked merely because a radio is connected.

### Source
`docs/plans/RADIO-DATA-INTEGRATION.md` §4/§7; Room schema 21; ADR-227.

### Status
TODO

---

## RADCHAT-STOP-01 — Stop an unacknowledged radio retry (2026-10-29)

### Setup
Two paired Profile M stations with Wi-Fi off, the radio gateway connected on both. Arrange for the receiving radio to be off
or out of range after the sender keys its first text frame.

### Steps
1. Send one direct text and wait until its bubble reads **"Radio · sent, waiting for acknowledgement"**.
2. Tap the visible **Stop** beside that outgoing message's radio delivery line (or open its context menu and choose **Stop sending**).
3. Restore the receiving radio. Wait longer than 25 seconds, then use the normal failed-message retry affordance and send again.
4. Repeat step 2 while an ACK is deliberately delayed but still arrives after Stop.

### Pass
- Stop is offered only while the outgoing radio note is awaiting an ACK or held for a radio connection; it removes the local
  outbox row, reads **"Stopped retrying by radio; delivery is unconfirmed"**, and emits no more `radio.tx.text` after 25 s.
- A manual retry is still possible. An ACK already in flight after Stop wins honestly: the bubble becomes Delivered rather than
  claiming it failed.

### Source
ADR-227 amendment 3; `RadioChatBridge.stopRetry`; `radio.retry.stop` probe.

### Status
TODO

---

## RADUI-DEV01 — The redesigned radio page (redesign v2, 2026-10-28)

### Setup
Both apps rebuilt from the current tree. Phone (Android) and Windows desktop. Two radios are not required for the layout
pass: the page renders without a radio, and with one connected it is the same screen in its "linked" state.

### Steps
1. Phone: open the radio page from Settings → "Radio gateway (beta)". With the gateway **off**, confirm the page shows the
   station plate ("No radio set up yet", "Radio gateway is off."), the three readiness steps, and **no** scan/security/mode
   sections (nothing has an outlined card: only the plate and any attention strip are filled).
2. Turn the gateway on. Confirm: the plate gains the tone wash and the master switch reads On; the sections "This link"
   (only when a radio is remembered), "Nearby radios", "Security profile", "Operational mode", "Radio diagnostics" appear as
   a small-caps label with hairline-separated rows.
3. Tap "Scan for radios" in the **Nearby radios** header. Confirm the pill changes to "Stop (Ns)", devices appear as rows with
   a RADIO / SERIAL SPP / OTHER chip, and `Pair` / `Use this radio` is on the right of each row.
4. Connect a radio, then confirm the "This link" rows show radio name, address, profile and callsign, and that `Forget` is the
   only action in that section.
5. Security: tap Profile M while not authorised → the authorisation sheet opens **inside the window** (on Windows it must not
   appear as a separate native window). Tick the acknowledgement, type a callsign, confirm.
6. Diagnostics: with no link, "Send" is disabled and the row explains that a test message needs a live link; with a link, tap
   Send → the RF warning sheet, "Transmit now" keys the radio.
7. Android voice (when the voice section is present): the listen switch row, phase sentence, level bar and hold-to-talk behave
   as before (this was a restyle only).
8. Desktop: widen the window to maximised. The page stays **one centred column, no wider than 720 dp** — no second, shorter
   column and no stretched rows. Repeat steps 1–6 and confirm nothing is clipped at 100 % and 125 % Windows scaling.

### Pass Line
```text
PASS: the page reads top-to-bottom as plate → (permission / candidate strips only when they apply) → This link → readiness
steps → Nearby radios → Security profile → Operational mode → Radio voice → Radio diagnostics; every section is a label plus
hairline rows; the only filled surfaces are the station plate and a strip that needs an answer; both sheets open inside the
window on Windows; the desktop column is centred and at most 720 dp wide; every controller action still does what it did
before (scan, pair, connect, reconnect, forget, profile, authorise, modes, test message, voice).
```

Interpretation if it fails: a section that looks like a card again means `HubShapes`/`hubRuleBelow` were bypassed; a sheet in
its own window on Windows means `AlertDialog` came back instead of `FlashConfirmHost`; a hardcoded colour means
`HubTone`/`colors.*` were bypassed (grep the radio package for `Color(0xFF`).

### Source
`docs/ui/radio-gateway.md` "Redesign v2" (2026-10-28); ADR-226/227/228/229 unchanged (wiring untouched).

---

## RADUI-DEV02 - Redesign v3 on a phone (2026-11-05)

### Setup
Android app built from `design/radio-gateway-v3` and installed on the usual handset. One handheld radio (VR-N76 or
UV-Pro) for the live steps; steps 1-6 also work with the debug demo (Settings -> Radio gateway opens on a connected
VR-N76 with UV-Pro listed and audio listening).

### Steps
1. Settings -> "Radio gateway (beta)". With the gateway **off**: the plate reads "No radio paired" / "Radio gateway is
   off.", a full-width **Turn on** button sits under the sentence, the intro sentence follows, then the three steps under
   "Before you turn it on". No security/mode/scan sections are visible.
2. Tap **Turn on** (and separately the switch). The plate reads "Radio gateway is on."; "Your radios" shows
   "None paired yet" with the **filled** "Pair a new radio" button.
3. Tap **Pair a new radio**. A sheet opens **and the scan starts by itself** ("Scanning for nearby radios…" plus
   "Stop (N s)"); devices appear ranked with a RADIO / SERIAL SPP / OTHER chip and dBm. Close the sheet -> the scan stops.
4. Pair the radio. The sheet closes; the plate shows the radio name with "Connecting…"/"Connected to <name>."; the talk bar
   appears above the bottom bar (radio audio switch + level + hold-to-talk).
5. "Your radios" shows the radio with an **In use** chip, and "Pair a new radio" is now a **quiet outlined** button, not a
   second filled one.
6. Gear -> **Radio settings**: Security profile (M / A), Operational mode (1 / 2 / 4 / 5 with Active / Coming later), This
   radio (name, address, callsign), Send a test message, Forget this radio. Tapping Profile M without authorisation opens
   the authorisation sheet; Forget returns to "No radio paired".
7. Talk bar with the link up: turn Listen on -> "Listening" and level bars; **hold** Hold to talk -> the control turns
   **warm** and reads "Talking…", "Talking" and an "On air" chip appear, the radio keys and audio goes out. Release -> back
   to Listening.
8. Switch the radio off (link down). The plate shows the lost sentence and Reconnect; the talk bar reads "No link" and its
   control says "Reconnect the radio to talk." and **does not key anything**.
9. With a second paired radio in the list, tap **Use** -> "Use another radio?" appears; Cancel keeps the current radio,
   confirm switches.
10. Scroll to the end of the page: the last row ("This link" / mode) must be fully readable above the talk bar, never
    hidden behind it.

### Pass Line
```text
PASS: the off state offers Turn on; turning it on shows the paired radios and one filled "Pair a new radio"; that button
opens a sheet that starts scanning and stops when it is closed; security profile and operational mode live only in the
settings sheet; the talk bar sits above the bottom bar with hold-to-talk, turns warm with "Talking…" while keyed, and is
disabled with a reason when the link is down; no row is covered by the talk bar at the end of the scroll; no inline
colour, no stock Material control.
```

Interpretation if it fails: a second filled button means the `primary = state.rememberedRadioName == null` rule was lost;
a live PTT while disconnected means `linkLive` is not wired; a scan that does not start means the sheet's `LaunchedEffect`
was removed; a talk bar that covers content means the dock was moved back into the scroll area.

### Source
`docs/ui/radio-gateway.md` "Redesign v3" (2026-11-05).

---

## RADUI-DEV03 - Redesign v3 on Windows (2026-11-05)

### Setup
Desktop app from `design/radio-gateway-v3`, window at 1440x900 and then maximised; Windows scaling 100 %, 125 % and 150 %.

### Steps
1. Open the radio page (desktop demo entry or Settings -> Radio gateway). The column is centred and no wider than 720 dp.
2. Confirm the **audio panel is not docked** on a wide window: it sits in the flow directly under the station plate and is
   visible without scrolling. On a window narrower than 900 dp it becomes the bottom dock instead.
3. Desktop hosts report no radio voice, so the audio panel must be **absent** and leave no empty gap.
4. Gear -> Radio settings and "Pair a new radio" must both open inside the window (no separate native window) and Esc must
   close them.
5. Keyboard: Tab to "Hold to talk" (when audio is available), hold **Space** -> talking, release -> stops; auto-repeat must
   not restart the transmission. Arrow keys move between the radio choices in each settings group.
6. Repeat at 125 % and 150 % scaling: nothing clipped, no horizontal scrollbar.

### Pass Line
```text
PASS: wide window shows plate -> audio panel -> radios -> help -> This link in one centred column; the panel is absent
where the host has no voice; both sheets stay inside the window; Space holds and releases the PTT; scaling does not clip.
```

### Source
`docs/ui/radio-gateway.md` "Redesign v3".

---

## RADUI-DEV04 - Screen reader and keyboard transmit (2026-11-05)

### Setup
Android with TalkBack (and Switch Access if available); desktop with NVDA or Narrator. Radio connected and listening.

### Steps
1. TalkBack: focus the station state. It should be announced when it changes (polite live region), not only when focused.
2. TalkBack: focus the talk control. The name is "Hold to talk through the radio"; the state reads Ready / Talking. Note
   **whether a double-tap transmits** — the hold gesture is not reachable for a screen reader, and this must not silently
   key the radio.
3. Keyboard (desktop): Space/Enter press-and-hold transmits while held; releasing stops; holding the key down must not
   re-trigger and must not get stuck transmitting.
4. Switch Access: record whether the talk control can be activated at all.
5. Report the result even if the only finding is "screen readers cannot hold a PTT" — that is the current limitation.

### Pass Line
```text
PASS: state changes are announced; the talk control has a name and a state; the keyboard holds and releases cleanly and
never sticks; the screen-reader limitation is recorded rather than hidden.
```

### Source
`docs/ui/radio-gateway.md` "Redesign v3" (Impeccable Assessment B, WCAG 2.1.1 / 4.1.3).

`FlashRadioGatewayComponents.kt`, `FlashRadioGatewayScreen.kt`, `FlashRadioVoiceCard.kt`.

### Status
TODO (owner visual pass; unit tests green: `:ui:chat:jvmTest --tests "*Radio*"`, 43 tests)

---

## RADCHAT-DEV02 — Air Capture Confidentiality Under Profile M (BT-R08-M)

### Setup
- Station 1 and Station 2 operating under Profile M (Encrypted).
- Monitoring receiver (RTL-SDR / Direwolf / audio demodulator) tuned to the RF frequency.

### Steps
1. On Station 1, transmit message containing distinct string: `"CONFIDENTIAL_COORDINATES_47N_122W"`.
2. Inspect demodulated AX.25 frame in Direwolf / SDR packet log.
3. Verify AX.25 Destination address is `FLASH-0` and Source address is a rotating 6-character tag.
4. Verify hex and ASCII payload contains zero occurrences of `"CONFIDENTIAL"` or `"COORDINATES"`.

### Pass Line
```text
PASS BT-R08-M: Air capture under Profile M contains zero plaintext substrings; all frame bodies are AEAD ciphertext with rotating tags.
```

### Source
Plan R §8 (`docs/plans/RADIO-GATEWAY-PLAN.md` §8 and §11).

### Status
TODO (Owner physical execution per `runbook-R3.md`)

---

## RADCHAT-DEV03 — Air Capture Transparency Under Profile A (BT-R08-A)

### Setup
- Station 1 operating under Profile A (Plaintext Signed) with callsign set (e.g. `W1AW`).
- Monitoring receiver (RTL-SDR / Direwolf) recording channel traffic.

### Steps
1. On Station 1, transmit: `"CQ CQ DE W1AW TEST"`.
2. Capture frame on SDR.
3. Verify AX.25 Source address is `W1AW`.
4. Verify payload contains clear-text `"CQ CQ DE W1AW TEST"` followed by valid 64-byte ECDSA P-256 signature.

### Pass Line
```text
PASS BT-R08-A: Air capture under Profile A displays operator callsign in AX.25 source and valid ECDSA signature.
```

### Source
Plan R §8 (`docs/plans/RADIO-GATEWAY-PLAN.md` §8 and §11).

### Status
TODO (Owner physical execution per `runbook-R3.md`)

---

## RADCHAT-DEV04 — RF Loss Recovery & Backoff Retransmission (BT-R09)

### Setup
- Two stations running Flash over physical radios.
- Station 2's antenna disconnected or RF path attenuated to induce packet loss.

### Steps
1. Station 1 transmits message: `"Recovery message BT-R09"`.
2. Station 1 enters `'sent by radio, waiting'` and steps through backoff retry attempts (attempts 1 to 5).
3. Reconnect Station 2 antenna during attempt 3.
4. Station 2 receives retransmitted frame, displays message, and emits cryptographic ACK.
5. Station 1 receives ACK and marks message `'delivered'`.

### Pass Line
```text
PASS BT-R09: Radio message re-transmits through retry backoff upon temporary RF interruption, and completes with 'delivered' once RF path is restored.
```

### Source
Plan R §7 (`docs/plans/RADIO-GATEWAY-PLAN.md` §7 and §11).

### Status
TODO (Owner physical execution per `runbook-R3.md`)

## Radio audio bridge probes (stream R-audio, BT-R10, 2026-10-16)

All TODO; probes are read-only; the keying step in the runbook needs a dummy load and is the owner only.

### `BT-R10` — Hardware Radio Audio Bridge Spike on Physical VR-N76
- **Setup:** Vero Telecom VR-N76 handheld transceiver (firmware with Bluetooth HFP and VOX), Windows 11 PC with Intel Bluetooth adapter, Android test phone (API 31+), optional secondary receiver / SDR on test frequency (e.g. 144.625 MHz into 50-ohm dummy load).
- **Steps:**
  1. Complete numbered execution steps in `logs/streams/R-audio/runbook-BT-R10.md` (Part A on Windows, Part B on Android, Part C for turn-taking).
  2. Collect diagnostic outputs (`report-audio-probe.json`, Logcat, and monitor audio recording).
  3. Fill the results table in runbook §5 and sign off the owner decision template (§6).
- **Pass:** The four core questions of Plan R §9 are answered in writing with empirical device evidence; owner selects Option 1, 2, or 3.
- **Source:** `docs/plans/RADIO-GATEWAY-PLAN.md` §9 & §11, ADR-210, `logs/streams/R-audio/runbook-BT-R10.md`.
- **Status:** TODO

---

### `RADAUD-01` — Windows Audio Endpoint Enumeration of Radio Hands-Free Device
- **Setup:** VR-N76 paired to Windows 11 PC via Bluetooth with Hands-Free Telephony enabled.
- **Steps:**
  1. Run `tools\flash-gradle.cmd :desktop:radioAudioProbe -PradioArgs="--json --out report.json"`.
  2. Inspect generated report and console table.
- **Pass:** `VR-N76 Hands-Free HF` is enumerated under `windowsEndpoints`, classified as `RADIO_HANDS_FREE`, and reported as `UNPLUGGED (0x8)` with the explanation that Windows opens SCO only on active communications streams.
- **Source:** Phase R4 / BT-R10 Step A1, ADR-212.
- **Status:** TODO

---

### `RADAUD-02` — Android In-App Bluetooth SCO Routing via `RadioAudioActivity`
- **Setup:** VR-N76 paired to Android test phone; debug build of `:app` installed.
- **Steps:**
  1. Launch `adb shell am start -n com.transfer.flash/com.transfer.flash.debug.radioaudio.RadioAudioActivity`.
  2. Tap "Grant Perms" and accept runtime permissions.
  3. Tap "Route SCO".
- **Pass:** Status card transitions to `"Active: Routed via setCommunicationDevice(VR-N76)"` on Android 12+ (or `"SCO Broadcast State: CONNECTED"` on legacy Android); `audioDeviceList` marks VR-N76 with green `[SCO READY]` badge. Tapping "Clear Route" cleanly returns to `"Idle"`.
- **Source:** Phase R4 / BT-R10 Step B4, ADR-212.
- **Status:** TODO

---

### `RADAUD-03` — VR-N76 Inbound Analog RF Discriminator Audio Routing
- **Setup:** VR-N76 routed to Android phone via SCO (`RADAUD-02`); secondary transmitter tuned to test frequency.
- **Steps:**
  1. Transmit voice audio from secondary transmitter to VR-N76.
  2. Open sound recorder app on phone while SCO route is held.
- **Pass:** Incoming analog RF audio is successfully captured by the phone's audio input via Bluetooth SCO uplink without silence or distortion.
- **Source:** Phase R4 / BT-R10 Step B5, ADR-210.
- **Status:** TODO

---

### `RADAUD-04` — VR-N76 Bluetooth VOX Syllabic Attack and Unkey Latency
- **Setup:** VR-N76 VOX enabled (*Menu -> Settings -> VOX -> ON*); secondary receiver/monitor on test frequency.
- **Steps:**
  1. Stream spoken test audio through the VR-N76 Hands-Free playback endpoint.
  2. Record on secondary monitor receiver.
  3. Measure time delta between first spoken syllable and RF carrier activation, and time between speech end and transmitter unkey.
- **Pass:** Attack delay and unkey delay are measured and recorded in milliseconds; first syllable clipping is evaluated for speech intelligibility.
- **Source:** Phase R4 / BT-R10 Step A4 & B6, ADR-210.
- **Status:** TODO

---

## Flash Hub competition entry — "Command Deck" (package `opencode`, 2026-10-18)

A standalone design entry (see `docs/ui/hub-competition-command-deck.md`). It modifies no production file and has no entry in
the app, so these checks are run from the **preview window** — `.\tools\flash-gradle.cmd :desktop:opencodeHubShowcase`
(a `flash tools` task; the desktop must not already be running, and the Gradle lock means one build at a time) — or from
**Android Studio previews** (`HcPreviews.kt`, 42 previews under the group "Command Deck"). No device is needed and no
emulator is involved. All TODO.

### `HCDECK-01` — The five pages in all six hub states (preview matrix)
- **Setup:** `.\tools\flash-gradle.cmd :desktop:opencodeHubShowcase` (or the preview group "Command Deck"); no device needed.
- **Steps:**
  1. Open every preview named `Command Center · …`, `Directory · …`, `Announcements · …`, `Trust Vault · …`, `Rosters · …` (6 states each).
  2. For each, check the page fills the frame with no clipped card, no letterbox, no blank region and no text overflowing its container.
  3. Check the phone frame (412dp) shows one column and the pushed detail; the desktop frame (1180dp) shows list + detail.
- **Pass:** All 30 page × state combinations render; `empty & offline` shows the empty state (not a blank page or a crash) on every page; long names/ids ellipsise rather than overflow; no page needs horizontal scrolling except the deliberate chip/filter rows.
- **Source:** `docs/ui/hub-competition-command-deck.md` §3, §8.
- **Status:** TODO

### `HCDECK-02` — Directory: search, filters, and colleague card honesty
- **Setup:** Preview `Directory · active & sealed` (mobile and desktop).
- **Steps:**
  1. Type a name and a device id into the search field; check the filter chip counts change with the query.
  2. Open a department card and a colleague card.
  3. Compare the colleague card against `Directory · empty & offline`.
- **Pass:** Counts match what the list shows; a colleague with an unproved statement shows "does not match a live key" with Message/Call disabled and the reason in words; reachability reads differently for on-LAN / through-hub / unreachable; the seal sentence names the actual path (direct when nearby, published key otherwise); empty state appears when the directory has never synced.
- **Source:** `docs/ui/hub-competition-command-deck.md` §3 (page 2).
- **Status:** TODO

### `HCDECK-03` — Announcements: posting rights, composer validation, plaintext notice
- **Setup:** Previews `Announcements · active & sealed (department head)` and `Announcements · organisation-wide poster`.
- **Steps:**
  1. Compare the audience selector in both previews.
  2. Tap Post with an empty title, then with an empty body, then with a long body.
  3. Check the notice about who can read an announcement.
- **Pass:** Department-head grants exactly that department as the audience; organisation-wide grants every department; validation appears inline (not as a silently disabled button); the composer and the reader both say the announcement is readable on the hub (ADR-138); unread count and pinned posts appear first.
- **Source:** `docs/ui/hub-competition-command-deck.md` §3 (page 3), ADR-138.
- **Status:** TODO

### `HCDECK-04` — Trust vault: certificate, delegation, key rotation, leave
- **Setup:** Previews `Trust Vault · active & sealed`, `Trust Vault · enrolling`, `Trust Vault · cert revoked / expired`.
- **Steps:**
  1. In `enrolling`, read the step rail: one step current, earlier done, later pending, with a detail line each.
  2. In `active & sealed`, start the sealing-key rotation and confirm it is a two-step action.
  3. In `cert revoked / expired`, check which actions are still offered and the wording about the LAN path.
  4. Open the leave-organisation confirm.
- **Pass:** Certificate serial/fingerprint/validity and the delegation chain are visible with a verdict for each link; the revocation list shows its revision; the offline lease says how many days are left and what still works without the hub; rotation and leave each need an explicit second step and explain the consequence; the revoked state does not pretend anything still works on the hub path.
- **Source:** `docs/ui/hub-competition-command-deck.md` §3 (page 4).
- **Status:** TODO

### `HCDECK-05` — Rosters and relay bridge: verified state, join requests, kept content
- **Setup:** Previews `Rosters · active & sealed`, `Rosters · relay degraded`.
- **Steps:**
  1. Open a roster row, then a member row.
  2. Approve one pending join request and decline another.
  3. Read the bridge row and the note about removed members.
- **Pass:** Roster validity days, member count and pending count agree between row and detail; each member shows key and pairing state; Approve/Decline resolve visibly (handled state, no dead rows); the bridge adoption/latency/signal read consistently; the removed-member note says the member keeps what it already received.
- **Source:** `docs/ui/hub-competition-command-deck.md` §3 (page 5).
- **Status:** TODO

### `HCDECK-06` — Judge's control bar switches everything live
- **Setup:** `.\tools\flash-gradle.cmd :desktop:opencodeHubShowcase` (this is what the bar is for), or the preview `Showcase · Judge's control bar`.
- **Steps:**
  1. Cycle all six hub states and confirm every page updates at once (no page keeps the previous state's data).
  2. Switch form factor between Mobile (412dp) and Desktop split-pane (1180dp) on each page: the two-pane layout must appear/disappear at the real breakpoint.
  3. Switch Dark/Light, High/Reduced motion, and page; then hide the bar with its close button and bring it back with the "Judge" button.
- **Pass:** Six states × five pages × two form factors all render; the two-pane layout appears only at the desktop width; light theme keeps every tone readable (no invisible text, no wrong contrast); hiding/restoring the bar does not disturb the page; the bar never covers the page's own primary action.
- **Source:** `docs/ui/hub-competition-command-deck.md` §4.
- **Status:** TODO

### `HCDECK-07` — Reduced motion and the device performance flags
- **Setup:** `.\tools\flash-gradle.cmd :desktop:opencodeHubShowcase` (switch the bar to Reduced motion), or the previews `Motion reduced · command center` and `Motion reduced · relay degraded`.
- **Steps:**
  1. In reduced motion, check every pulse dot, ring gauge and crossfade is static (no looping animation).
  2. If hosted on a device with `ultraLowUi` and/or `minimalChrome` active, check the gradient washes and shadows are gone.
- **Pass:** No looping animation under reduced motion; the design still reads correctly without the washes/shadows (state is not carried by the wash); no frame drops or jank on the low-end device.
- **Source:** `docs/ui/hub-competition-command-deck.md` §5; `ui/theme/.../FlashMotion.kt`.
- **Status:** TODO

## 4zzzzzzzzzz. External audit fixes (HAUD, 2026-10-19; see `logs/progress.md`)

All fixes were written but not built when logged; `:server:test` and `:core:messaging:jvmTest` are green as of 2026-10-20 (see the entry in `logs/progress.md`). The device checks below are still owed. Source: external hub/groups audit verified in `logs/progress.md` "HAUD-01..08".

- **HAUD-01 — org-wide group appears.** Setup: console creates a group, department "Organisation-wide", join mode "Needs approval". Steps: on an enrolled phone and the desktop (other department), open Hub, refresh. Pass: the group is listed; Join sends a request; the admin sees it. Status: TODO
- **HAUD-02 — added-by-admin group appears after restart.** Setup: admin adds the device to a hub group while the app is closed. Steps: start the app. Pass: the group chat is in Chats without opening Hub or waiting for the periodic sync; log `org.roster.conversation`. Status: TODO
- **HAUD-03 — department page lists its groups.** Steps: Hub, tap a department that has a group. Pass: the group shows under it. Status: TODO
- **HAUD-04 — department head moderates.** Setup: console login as department head, announcement authored by a head in own department. Steps: delete, pin, unpin; repeat on an org-admin-authored department post. Pass: own-head posts work; the org-admin post answers 403 (no 500). Status: TODO
- **HAUD-05 — hub restart (new epoch).** Steps: sync announcements, restart the hub with a fresh database, add 3 announcements, refresh. Pass: the app shows exactly the new set, none missing. Status: TODO
- **HAUD-06 — reader scrolls / search scope.** Steps: open a long announcement on a phone; search from a department view. Pass: text scrolls and the action buttons are reachable; results are that department's only. Status: TODO

## 4zzzzzzzzzzz. Radio link fixes (RADFIX, 2026-10-20; see `logs/progress.md` and ADR-214)

Written and unit-tested (RADFIX-U01 `RadioServiceIdentityTest`, RADFIX-U02 `RadioGatewayUiMapperTest`), **not device-verified**. Source: `docs/audit/2026-10-20-hub-audio-files-and-radio-investigation.md` F3.1–F3.3.

### RADFIX-D01 — Android: the radio link holds, and a reconnect skips the channel probe

- **Setup:** Android phone with the radio bonded (the **control** entry, not the audio one), radio on, KISS TNC enabled, antenna or dummy load connected.
- **Steps:** Radio tab → pick the radio → Connect. Leave it connected for 10 minutes. Then switch the radio off and on, and watch the reconnect.
- **Pass:** Log shows `radio.link.attempt strategy=insecure-... result=ok` (or `insecure-chN`) then `radio.link.up`; no `radio.link.down reason=eof` within 3 s of `radio.link.up`; the status stays CONNECTED for the whole 10 minutes; after the power cycle it reconnects using the cached channel (`strategy=insecure-chN`, not from `insecure-sdp`).
- **Source:** ADR-214, `AndroidBluetoothCatalog.openRadioLink`, `KissTncDriver`.
- **Status:** TODO

### RADFIX-D02 — The radio's audio entry is ordered last, not offered as the radio

- **Setup:** Android phone where Bluetooth lists the radio twice with the same name (audio + control), both bonded if possible.
- **Steps:** Radio tab → scan/refresh the candidate list. Then try connecting to the audio entry on purpose (a remembered radio, if the UI allows it).
- **Pass:** The control entry appears first as a known radio; the audio entry is ranked last (Other), not hidden. Connecting to the audio entry fails with a sentence naming the audio device / KISS TNC and never reports CONNECTED.
- **Source:** ADR-214, `RadioServiceIdentity`, `AndroidRadioDiscovery.pairedDevices`.
- **Status:** TODO

### RADFIX-D03 — KISS TNC off: the app says the radio closed the link (Android and Windows)

- **Setup:** Radio on and bonded, **KISS TNC disabled** in the radio menu.
- **Steps:** Connect from the Radio tab. Wait for the retries to stop (5 attempts). Then enable KISS TNC and tap Reconnect.
- **Pass:** Within about 3 s of the attempt the status sentence reads "The radio accepted the Bluetooth link, then closed the data channel." with the next step naming Menu → General Settings → KISS TNC; the log shows `radio.link.up` followed by `radio.link.down reason=eof` in the same attempt. After enabling KISS TNC the link stays up.
- **Source:** `RadioFailureReason.RADIO_CLOSED_LINK`, `TncLinkState.Waiting.upMs`.
- **Status:** TODO

### RADFIX-D04 — Windows: pairing the audio entry is explained, the control entry works

- **Setup:** Windows desktop, the radio not paired. Pair only the entry that installs no COM port (the audio device).
- **Steps:** Radio tab → Connect to that remembered radio. Then remove it, pair the other entry with the same name, and Connect.
- **Pass:** The first attempt fails with the radio-not-found sentence **plus** "If Windows lists the radio twice, this entry is its audio device…"; the second attempt resolves a COM port and connects (RADLNK-D03 still covers the port mapping itself).
- **Source:** `WindowsRadioDiscovery.openLink`, ADR-214.
- **Status:** TODO

### RADFIX-D05 — The disabled test button explains itself (no transmission)

- **Setup:** Any host, radio not connected.
- **Steps:** Radio tab → open the Radio diagnostics section. Then connect the radio (no transmit) and look again. **Do not press Transmit now.**
- **Pass:** While disconnected the card shows "Connect a radio first: the test message is sent over the radio link…" and the button is disabled; once CONNECTED the sentence disappears and the button enables. The transmission itself stays RADWIRE-D03 (owner, dummy load).
- **Source:** `FlashRadioDiagnosticsCard`, `FlashRadioCopy.TEST_MESSAGE_NEEDS_LINK`.
- **Status:** TODO


## 4zzzzzzzzzzzz. Hub files P2 — client transport (HUBFILE-C, 2026-10-20; see `docs/plans/HUB-FILES-PLAN.md` section 9 and ADR-215)

Built and unit-tested (`HubFileSealingTest`, `HubFileDtosTest`, `RealHubFilesApiTest`, `HubFileStateCodecTest`,
`HubFileTransfersTest`, `DiskHubFileStorageTest`, `:server` `E2eHubFileTransferContractTest`), **not deployed, not
device-verified**. Nothing in the app calls the engine yet: these checks need P3 (the chat message and the UI) or a
debug entry point that P3 adds. They are listed now so they are not forgotten (AGENTS.md section 35).

*Update 2026-10-20:* P3 now drives the engine from chat for 1:1 files (section 4zzzzzzzzzzzzz below), so C01..C06 can be
run by sending a file in a 1:1 chat to a colleague who is not on the same network. "needs P3" below is met.

### HUBFILE-C01 — A sealed file crosses a deployed hub between two real devices

- **Setup:** test hub deployed with P1 + P2 (`docs/deploy/HUB-SERVER-DEPLOYMENT.md`), two enrolled devices (one Android, one desktop), not on the same LAN.
- **Steps:** send a 20 MB file from the phone to the desktop through the hub; then the reverse.
- **Pass:** both ends log `hubfile.upload step=done chunks=20/20` / `hubfile.download step=done chunks=20/20`; the received file's SHA-256 equals the source's; on the hub, `data/files/<id>/0.chunk` contains no 32-byte run of the source (check with a script); the audit shows only 8-character ids.
- **Source:** HF-C2..C4, ADR-215 D1.
- **Status:** TODO (needs P3)

### HUBFILE-C02 — An upload cut by a Wi-Fi to mobile-data switch continues where it stopped

- **Setup:** as C01, phone on Wi-Fi, a 50 MB file.
- **Steps:** start the send; at about 40 % turn Wi-Fi off so the phone falls back to mobile data (or walk out of range). Do not touch the app.
- **Pass:** at most one request runs into the 60 s timeout (`hubfile.upload step=interrupted reason=Offline` or a retry line, then progress continues); the hub receives every chunk index exactly once more than it already had (no re-send of chunks below the cut: `file.chunk` audit lines for low indexes appear once); the recipient's file hash matches.
- **Source:** HF-C4 `HubTransferPolicy.requestTimeoutMs`, situation 1.
- **Status:** TODO (needs P3)

### HUBFILE-C03 — An app killed mid-upload and mid-download resumes from its record

- **Setup:** as C01, a 50 MB file.
- **Steps:** (a) during the upload, force-stop the sending app at about 30 %, reopen it; (b) during the download, force-stop the receiving app at about 60 %, reopen it.
- **Pass:** (a) the sender logs `hubfile.upload step=resume chunks=N/51` with N ≥ the chunks the hub had, and the hub's `file.create` audit line appears once; (b) the receiver logs `hubfile.download step=resume` and fetches only `51 − N` chunks (`file.read` audit lines); both files hash equal.
- **Source:** HF-C4 situations 1 and 2.
- **Status:** TODO (needs P3)

### HUBFILE-C04 — A hub restart in the middle of a transfer costs one retry, not the transfer

- **Setup:** as C01, a 50 MB file, shell access to the hub host.
- **Steps:** during the download, restart the hub service (`systemctl restart flash-hub` or the deploy profile's equivalent).
- **Pass:** the receiver logs retries or `interrupted reason=Offline`, then continues from the same chunk once the hub is back; no full re-download (`hubfile.download step=refetch` must NOT appear).
- **Source:** HF-C4, `docs/protocol.md` "Client transfer behaviour".
- **Status:** TODO (needs P3)

### HUBFILE-C05 — A phone whose storage is nearly full pauses instead of failing

- **Setup:** Android phone with less free space than the file plus 8 MB.
- **Steps:** receive a 50 MB file through the hub; free space; retry.
- **Pass:** first run ends `interrupted reason=NoSpace` with the sentence "There is not enough free space on this device. Free some space and it will continue."; after freeing space the download continues from its record.
- **Source:** HF-C4 `NoSpace`, `HubFileText.reason`.
- **Status:** TODO (needs P3)

### HUBFILE-C06 — The exact limit and one byte over, against a deployed hub

- **Setup:** deployed hub with `maxFileBytes` at its 50 MB default.
- **Steps:** send a file of exactly 52 428 800 bytes, then one of 52 428 801 bytes.
- **Pass:** the first arrives (51 chunks); the second is refused on the phone before any request, with the `HUB_FILE_TOO_LARGE` sentence naming 50 MB.
- **Source:** P2 plan defect (sealing allowance), `FileStore.create`.
- **Status:** TODO (needs P3)

### MEAS-HUBFILE-01 — Hub file throughput and CPU on a phone (measurement, backlog section 5 rules)

- **Setup:** as C01, phone and hub on a known network; note the phone model, network type, hub host.
- **Steps:** send and receive a 50 MB file three times each.
- **Pass:** record average MB/s, the sealing/verification share of CPU (Android Studio profiler) and battery drain in `logs/experiments.md`. The only number known so far is synthetic: the JVM test host moved and verified 50 MB in about 10 s (`E2eHubFileTransferContractTest`, laptop, no network). *(measure)*
- **Source:** AGENTS.md section 23.
- **Status:** TODO (needs P3)

## 4zzzzzzzzzzzzz. Hub files P3 — the file message, both hosts (HUBFILE-M, 2026-10-20; see `docs/plans/HUB-FILES-PLAN.md` section 9 and ADR-216)

Built and unit-tested (`HubFileBindingTest`, `HubFileRowsFuzzTest`, `RealFlashChatRepositoryHubFileTest`,
`HubFileBridgeTest`, `HubFileFrameCodecTest`, `HubFileDaoTest`, `ExternalSourcesAndInterceptorTest`,
`TransfersUiMapperTest`, `RealFlashChatRepositoryTest` U45, migrations 17 → 18 on both hosts), **not deployed, not
device-verified**. 1:1 only; a group file keeps the swarm path (D14). Setup for all: a test hub with P1–P3, two enrolled
devices with content sealing published, paired with each other unless the step says otherwise, **not** on the same LAN
(phone on mobile data, or two networks).

### HUBFILE-M01 — A file to a colleague with no direct path goes through the hub by itself

- **Steps:** in the 1:1 chat, attach a 10 MB PDF and send. Watch the bubble on both sides and the Transfers screen.
- **Pass:** sender logs `hubfile.send.claimed outcome=upload`, then `hubfile.upload step=done`, then `hubfile.ticket.queued`; the sender's bubble reads "Sending through the hub… · N%" while it uploads and the Transfers row shows "· Through the hub" with no Retry button; the recipient logs `hubfile.ticket.in fresh=true`, and its bubble reads "Receiving through the hub… · N%"; the received file opens and its SHA-256 equals the source's; the sender's message ends Delivered.
- **Source:** HF-M2, HF-M3, ADR-216.
- **Status:** TODO

### HUBFILE-M02 — With a direct path, nothing changes

- **Setup:** the same two devices on the same Wi-Fi with a live session.
- **Steps:** send the same file.
- **Pass:** no `hubfile.send.claimed` line; the transfer is the ordinary LAN transfer (no "Through the hub" label).
- **Source:** HF-M2 claim rule (`isDirectlyReachable`).
- **Status:** TODO

### HUBFILE-M03 — An app killed mid-upload and mid-download continues after reopening

- **Steps:** send a 50 MB file; at about 30 % force-stop the sender (Settings → Force stop, never clear data); reopen. Repeat on the recipient during the download.
- **Pass:** after reopening, the same Transfers row continues from about where it stopped (`hubfile.upload step=resume` / `hubfile.download step=resume`); one message, one received file, hash equal.
- **Source:** HubFileBinding `start()`, HubFileBindingTest U32/U44.
- **Status:** TODO

### HUBFILE-M04 — Wi-Fi to mobile data in the middle, both directions

- **Steps:** as HUBFILE-C02, but started from the chat; switch the network on the sender during the upload, then on the recipient during the download.
- **Pass:** the bubble shows "The hub cannot be reached. It will continue when the connection is back." at most briefly (never "Waiting for Wi-Fi."), then continues; no chunk below the cut is sent again.
- **Source:** ADR-216, HUBFILE-U45, plan D16.
- **Status:** TODO

### HUBFILE-M05 — Pause, resume and cancel from the bubble and the Transfers screen

- **Steps:** pause an upload from the Transfers screen, wait 1 minute, resume; then cancel a second upload; then on the recipient, cancel a download half-way.
- **Pass:** pause stops traffic (no `file.chunk` audit lines while paused) and resume continues from the same chunk; the cancelled send's message turns Failed, `hubfile.ticket.dropped reason=cancelled` (or no ticket at all if it was not queued yet), and the hub no longer lists the file; the cancelled download leaves no partial file in the received folder.
- **Source:** HF-M5, HubFileBindingTest U30/U31, HUBFILE-U41.
- **Status:** TODO

### HUBFILE-M06 — A file from an unpaired colleague waits for a tap

- **Setup:** two colleagues in the same organisation who never paired; auto-download for documents switched on at the recipient.
- **Steps:** send a PDF.
- **Pass:** the recipient's bubble offers Accept/Decline and nothing downloads until Accept; with a paired sender and the same setting the file downloads by itself.
- **Source:** D18 refined, AGENTS.md section 19.
- **Status:** TODO

### HUBFILE-M07 — Too large, no sealing key, an old hub

- **Steps:** (a) set the hub's per-file limit to 5 MB in the console and send a 6 MB file; (b) send to a colleague whose sealing key is not published; (c) against a hub without file support (limit 0 / P0 hub), send a file.
- **Pass:** (a) the row starts Failed with "This file is 6 MB, and the hub accepts up to 5 MB per file. An administrator can raise the limit in the hub console." (sizes as the app prints them) and nothing is uploaded; (b) "Files can only go through the hub when content sealing is on for <name>."; (c) "This hub cannot carry files yet. Ask an administrator to update it."; each message is Failed, no Retry button.
- **Source:** HubFileBindingTest U28, HUBFILE-U42, plan section 6.
- **Status:** TODO

### HUBFILE-M08 — Android background limits

- **Setup:** Android 15 or later phone.
- **Steps:** start a 50 MB send, switch off the screen and leave the phone for 7 hours (or until the foreground-service timeout); then open the app.
- **Pass:** the timeout pauses the hub row (`pauseForSystem`), it is not cancelled or failed; on opening the app it continues by itself. On a Transsion handset record the Hiber freezer lines too (see the Transsion memory notes).
- **Source:** HF-M5, `TimeoutStopPlan`, HubFileBindingTest U44.
- **Status:** TODO

### HUBFILE-M09 — Desktop parity

- **Steps:** M01, M03 and M05 with the desktop as sender, then as recipient.
- **Pass:** the same results; received files land in `<received folder>/<transferId>/<name>`; the engine state is under `<stateDir>/hub-files`.
- **Source:** HF-M5 desktop wiring.
- **Status:** TODO

### HUBFILE-M10 — A file that expired on the hub before the recipient came online

- **Steps:** set retention to 1 day, send a file to a recipient that stays offline for more than a day, then bring it online.
- **Pass:** the recipient's bubble says "This file is no longer on the hub. Ask <name> to send it again." and offers no download; `hubfile.ticket.in expired=true`.
- **Source:** HUBFILE-U24.
- **Status:** TODO

## 4zzzzzzzzzzzzzz. Hub files P4 — group files, pruning, console Files card (HUBFILE-G, 2026-10-20; see `docs/plans/HUB-FILES-PLAN.md` section 9 and ADR-217)

Built and unit-tested (`RealFlashChatRepositoryHubFileTest` U50-U54, `HubFileFrameCodecTest` U20-U22, `HubFileDaoTest` U01-U05,
`FlashJvmMigrationsTest` U04, `filelimits.test.mjs`), **not deployed, not device-verified**. Group files go through the hub only
for a **hub-linked group** (D21), and only to the members the direct pipeline could not reach (D23). Setup for all: a test hub
with P1-P4, three enrolled devices A, B, C in one hub-linked group, A and B on one LAN, C on mobile data.

### HUBFILE-G01 — A group file reaches the member the LAN cannot

- **Steps:** A sends a 10 MB PDF to the group. B is on A's LAN; C is not.
- **Pass:** A logs `group.file.fanout ... hub=1`, then `hubfile.send.claimed group=true`, then `hubfile.upload step=done`; B receives the file by the normal LAN path (no `hubfile.ticket.in` on B); C logs `hubfile.ticket.in fresh=true`, shows the file in the **group** chat, and downloads it with an equal SHA-256; A's message ends Delivered only after both B and C acknowledged.
- **Source:** ADR-217, HUBFILE-P4-U50/U51.
- **Status:** TODO

### HUBFILE-G02 — Nobody is reachable directly

- **Steps:** A on its own network sends to B and C.
- **Pass:** one upload (hub console shows one file, not two); both members get a ticket; each downloads; A's row in Transfers shows the group name or its short id and "Through the hub".
- **Source:** D23. **Status:** TODO

### HUBFILE-G03 — A member removed from the group cannot fetch

- **Steps:** A sends; before C downloads, the owner removes C; C tries to download.
- **Pass:** the download ends with the hub's refusal sentence (no partial file kept); `hubfile.group.drop` is NOT expected here (it is for refused tickets, not refused reads); hub audit shows a 403/404 for C.
- **Source:** security.md "A forged or unauthorised group ticket". **Status:** TODO

### HUBFILE-G04 — A group that is not linked to the hub keeps today's behaviour

- **Steps:** repeat G01 in a group that has no hub link.
- **Pass:** no `hubfile.*` lines on A; C simply does not get the file until it is reachable, exactly as before P4.
- **Source:** D21. **Status:** TODO

### HUBFILE-G05 — Forged ticket

- **Steps:** with a debug build, send C a group ticket whose author is not a member (or whose group is not linked).
- **Pass:** C stores nothing, logs `hubfile.group.drop reason=sender_not_allowed` (or `not_linked`), and sends no receipt.
- **Source:** HUBFILE-P4-U52. **Status:** TODO

### HUBFILE-G06 — Old rows disappear; rows a chat still shows do not

- **Steps:** with the device clock advanced 31 days (or a seeded database), start the app twice.
- **Pass:** `hubfile.rows.pruned count=N` on the first start with N greater than 0 for finished rows whose message was deleted; a finished file still visible in a chat keeps its row and its bubble stays openable.
- **Source:** HUBFILE-P4-U01..U05. **Status:** TODO

### HUBFILE-G07 — Console Files card

- **Steps:** open the hub console Settings; change each of the four file limits (per file, per device, hub total, retention); enter an invalid value (0, negative, a per-file limit above the hub total).
- **Pass:** valid values save and a new upload honours them; invalid values show the sentence naming the bound and nothing is saved; usage figures match `GET /admin/api/v1/files/stats`.
- **Source:** `filelimits.test.mjs`, P4-A. **Status:** TODO

### HUBFILE-G08 — Schema 18 to 19 upgrade keeps hub files

- **Steps:** install the P3 build, receive a hub file, upgrade to the P4 build without clearing data.
- **Pass:** the file still opens; no crash at start; old rows have no group id.
- **Source:** HUBFILE-P4-U04. **Status:** TODO

## 4zzzzzzzzzzzzzzz. Release 2.1.0 smoke checks (2026-10-20; see `CHANGELOG.md` and `docs/release-build.md`)

Run these on the **signed release APK and the installers that will be uploaded**, not on a debug build. Hub and radio are out of
scope for this release. Record results in the Results log; a FAIL blocks the upload.

### REL-01 — The uploaded APK is the release-signed one
- **Steps:** `apksigner verify --print-certs -v Flash-2.1.0.apk`; compare with `SHA256SUMS.txt`.
- **Pass:** v2 and v3 verify; `CN=Flash, OU=Release`; certificate SHA-256 `b695f4d6...e89af`; `versionName 2.1.0`, `versionCode 4`
  (`aapt dump badging`).
- **Status:** PASS 2026-11-08 for the 2.2.0 artifact — `dist/2.2.0/Flash-2.2.0.apk` matched
  `SHA256SUMS.txt` (`e53c4770…a55461`), verified with APK Signature Scheme v2 + v3, signer
  `CN=Flash, OU=Release` certificate SHA-256 `b695f4d6f36117037113a9cab6c1de3a3ab64d63e487c9cc913aa7bc611e89af`,
  `versionName 2.2.0` / `versionCode 5`. The APK identity is correct; the **device** upgrade is
  blocked separately (REL-02/03; debug-signed install). Evidence: `apksigner-dist-2.2.0.txt` and
  `install-signed-*.txt` in `%LOCALAPPDATA%\FlashTestEvidence\20261108T033000Z`.
  **Release-closeout rebuild 2026-11-08:** `dist/2.2.0/Flash-2.2.0.apk` SHA-256
  `2e5b257cc55592584f660e6fca203c724224fcde506d3fbfc50b27b381e080b6`, v2+v3 verified, signer
  `CN=Flash, OU=Release, O=Flash Project` cert SHA-256
  `b695f4d6f36117037113a9cab6c1de3a3ab64d63e487c9cc913aa7bc611e89af`, versionName 2.2.0 / code 5.
  The three per-ABI APKs and both installers were rebuilt in the same run; the stale unsigned APKs
  were removed from `dist` and preserved under the evidence baseline. Evidence:
  `release-final-20261108T131525Z\candidate.md`.

### REL-02 — Fresh install of the release APK (R8 build) on two phones
- **Steps:** install, open, grant permissions, pair the two phones, send a text, a photo and a 200 MB file, start a voice and a video call.
- **Pass:** no crash; the same flows that work on a debug build work on the R8 release build (release-only ProGuard failures are
  invisible to debug builds; no record in the logs says an R8 build of this tree was run on a device). No `FATAL EXCEPTION`/`ClassNotFound`/`NoSuchMethod` in logcat.
- **Source:** `docs/release-build.md`, progress 2026-09-04 ("nobody has installed the release APK"). **Status:** BLOCKED 2026-11-08 —
  the two available phones held a debug-signed 2.1.0 (`CN=Android Debug`, certificate SHA-256
  `703647c14178df601ce3f128e8b4f363911b21924a4f08c0014bed90ea1d7762`), so the release-signed 2.2.0
  was refused on both with `INSTALL_FAILED_UPDATE_INCOMPATIBLE: Existing package com.transfer.flash
  signatures do not match newer version; ignoring!`. Uninstall/clear is not authorized, so the R8
  release build was not run on a device. See the release blocker in `logs/handoff.md`.

### REL-03 — Update over an older release-signed build keeps data (MIG-01 for the release key)
- **Steps:** install `Flash-2.1.0-beta.apk` (release-signed, from `dist/2.1.0-beta`), pair and chat, then install `Flash-2.1.0.apk` over it.
- **Pass:** installs as an update; chats, pairings and groups are intact; no `A migration from` / Room error in logcat.
  versionCode 3 to 4. **Status:** BLOCKED 2026-11-08 — no release-signed 2.1.0 build was installed
  (the phones had debug-signed 2.1.0), so the release-key update path cannot be started. The debug
  2.1.0 → 2.2.0 upgrade did install over the existing data and keep chats/pairings; see MIG-01 and
  the Results log. Do not uninstall to force this.

### REL-04 — v2.0.0-beta (debug-signed) is refused as an update, as the README says
- **Steps:** install `v2.0.0-beta`, try to install 2.1.0 over it; then uninstall and install 2.1.0 clean.
- **Pass:** the over-install is refused with a signature conflict; the clean install works. The README/CHANGELOG instruction is accurate. **Status:** PARTIAL 2026-11-08 —
  the signature conflict half reproduced: the release-signed 2.2.0 was refused over the existing
  debug-signed 2.1.0 on both phones (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`). The specific v2.0.0-beta
  debug-key build and the uninstall → clean-install half were not run because uninstall/clear is not
  authorized. See the release blocker in `logs/handoff.md`.

### REL-05 — Windows MSI and EXE install, run, upgrade and uninstall
- **Steps:** on a clean Windows 11 user, install the MSI, launch, pair with a phone, chat, call; then install the EXE over it; then
  uninstall. Repeat the install on a PC that already has `%USERPROFILE%\.flash\chat\flash.db` (MIG-02).
- **Pass:** no admin prompt; SmartScreen shows only "unknown publisher"; the existing database opens and history is present;
  `desktop.log` has no Room/migration error; uninstall leaves the user's data.
- **Status:** BLOCKED 2026-11-08 — no Windows Sandbox/VM is available and installing on the owner's
  normal profile is forbidden; the rebuilt MSI/EXE exist and their metadata/identity can be checked,
  but install/run/upgrade/uninstall was not performed. See `release-final-20261108T131525Z\desktop-report.md`
  and `candidate.md`. Next: enable Windows Sandbox (or provide a clean Windows 11 VM) and run the steps.

### REL-06 — Settings: Enterprise and Radio entries do not mislead
- **Steps:** on a device that is not enrolled, open Settings; open "Radio gateway (beta)" and the Enterprise section.
- **Pass:** the radio page says it is beta and fails with a sentence (no fake controller, ERROR-660); Enterprise offers enrolment only.
  Nothing crashes with no hub and no radio. **Status:** PARTIAL 2026-11-08 — run on the non-enrolled
  Samsung SM-G986U1 with the 2.2.0 debug build: Settings → **Radio gateway (beta)** opened a page
  labelled **Beta**, showed "No radio set up yet / Radio gateway is off." and the three-band
  instructions, with no fake controller; Profile A was dimmed **Not supported** with its sentence;
  Enterprise & Organization offered only "Enrol with an invitation link". No crash. The **signed
  release artifact** was not installable (REL-02), so the release-gate confirmation is still owed.

### REL-07 — Manifest permissions behave on a clean install
- **Steps:** fresh install on Android 14 and Android 7/8 (BelFone SCP810 if available); do not open the Hiber/keep-alive screens.
- **Pass:** no unexpected permission prompt at first run (no Bluetooth or overlay prompt unless the user opens those features);
  notifications permission is asked once; the app does not crash on API 24-26 (notification APIs).
- **Status:** BLOCKED 2026-11-08 — no clean install was possible on the two phones (existing app data,
  and the release APK cannot install over the debug-signed install); no API 24–26 device was available.
  The in-place 2.2.0 debug start produced no permission crash, but that is not this test.

## 4zzzzzzzzzzzzzzzz. Network move and swarm greeting (2026-10-20; ERROR-742, ERROR-743)

### NETMOVE-01 — Reconnect after moving to another Wi-Fi
- **Setup:** phone and desktop paired and connected on Wi-Fi A; then move both (or just the phone) to Wi-Fi B on a different subnet.
- **Steps:** switch the phone's Wi-Fi to B, wait up to 60 s, with no manual action.
- **Pass:** the phone log shows `WS connecting address=<desktop's new IPv4>` soon after discovery finds it, a session comes up, the online dot becomes connected; no endless dials to Wi-Fi A addresses.
- **Source:** ERROR-743. **Status:** TODO

### SWM-48 — Group image after a session swap
- **Setup:** two-member group, swarm on, phone and desktop connected.
- **Steps:** send a 100 KB+ image from the phone right after (re)starting the phone app, so the first session may lack `sw1`.
- **Pass:** desktop log shows `SWARM: peer up` for the phone and the image arrives; the row does not stay at "accepted".
- **Source:** ERROR-742. **Status:** TODO

### DLOG-01 — A second desktop launch leaves the running log alone
- **Steps:** start the Windows app, note the last lines of `~/.flash/desktop.log`, launch the app a second time (shortcut or exe).
- **Pass:** the first window is brought to the front, and `desktop.log` still contains the earlier lines (no truncation, no NUL padding).
- **Source:** ERROR-744. **Status:** TODO

### TLS-ID-01 — Who dials the phone with a certificate the dialer refuses
- **Steps:** keep three or more Flash devices on one Wi-Fi, change the phone's network once, export the phone log after 10 minutes.
- **Pass:** every `WS handshake rejected from=<address>` line names a dialer address; the address belongs to a device whose pin for the phone is wrong or to a stale route. No such line for the desktop once both are connected.
- **Source:** ERROR-745. **Status:** TODO

## 4zzzzzzzzzzzzzzzzz. Hub tab redesign (HUBV, 2026-10-20; see `docs/ui/flash-hub-tab.md` "Redesign 2026-10-20")

Built and unit-tested (`FlashHubVisualMathTest`, `FlashHubStatusRowsTest`), compiled on both hosts, never run on a device. Use an enrolled device
with real hub data; items marked (D) are for the Windows desktop.

### HUBV-01 — Hero overview in both themes
- **Steps:** open the Hub tab in dark and in light theme. Look at the hero: monogram, name, connected dot, trust ring with days, three stat tiles.
- **Pass:** all readable in both themes; the dot breathes only while connected; the ring colour matches days left (green > 7, amber <= 7, red ended); stat numbers count up once on first show.
- **Source:** redesign 2026-10-20. **Status:** TODO

### HUBV-02 — Segment control and page slide
- **Steps:** tap News, People, Departments, Groups in order, then back; tap a stat tile.
- **Pass:** the indicator glides to the tapped pill, the page slides toward it (right when going forward, left going back), a stat tile opens its segment, each segment keeps its scroll position, the hero does not flicker.
- **Source:** redesign. **Status:** TODO

### HUBV-03 — Reduced motion
- **Steps:** turn on the system "remove animations" (or the app's reduce-motion setting), reopen the Hub, repeat HUBV-02.
- **Pass:** no slide, count-up, pulse, shimmer or stagger; pages crossfade or switch at once; the ring and bars show their final size immediately.
- **Source:** redesign. **Status:** TODO

### HUBV-04 — Low-tier, minimal chrome, ultra low UI
- **Steps:** on a low-end phone (or with the performance setting that turns on minimal chrome / ultra low UI) open the Hub and scroll News and People quickly.
- **Pass:** flat fills only (no gradient wash, no glow, no shimmer loop), scrolling stays smooth, nothing is clipped or unreadable.
- **Source:** redesign. **Status:** TODO

### HUBV-05 — Status strip and status page
- **Steps:** with the hub unreachable (airplane mode) open the Hub; tap the hero; tap "Refresh now"; reconnect.
- **Pass:** the strip changes tone and text with a crossfade, "Updating" turns its arrow; the status page shows Company server / Colleague list / Offline trust / Device clock with matching tones and sentences; Back closes it; Refresh is disabled while updating.
- **Source:** redesign. **Status:** TODO

### HUBV-06 — First load skeleton
- **Steps:** enrol a fresh device (or first open after install) on a slow network and open the tab.
- **Pass:** skeleton hero and rows shimmer, TalkBack reads one "Loading", content replaces it without a jump.
- **Source:** redesign. **Status:** TODO

### HUBV-07 — News cards and composer
- **Steps:** as a poster, open News: read an unread card, pin one, open the composer, type past the title and body limits.
- **Pass:** the unread dot pops out after read, a pinned card has the wash and the Pin chip, the counter bar turns amber then red near and over the limit, the failure banner expands in on an offline post.
- **Source:** redesign. **Status:** TODO

### HUBV-08 — Person sheet
- **Steps:** open a colleague on the LAN, one through the hub, one offline.
- **Pass:** the reachability card shows the right icon and tone for each (LAN success, hub accent, offline neutral) with the existing sentence; Message and Call still work; the honesty text is a note card.
- **Source:** redesign. **Status:** TODO

### HUBV-09 — Compact overlays and desktop two-pane (D)
- **Steps:** phone: open an announcement and a department, press Back each time. Desktop at a wide window: select the same items.
- **Pass:** phone: the page slides in and back out showing its own content during the exit; desktop: the list pane keeps its place and the detail pane updates.
- **Source:** redesign. **Status:** TODO

### HUBV-10 — Large font and TalkBack
- **Steps:** set the font size to the largest, open every segment, then walk the hero and a stat tile with TalkBack.
- **Pass:** no text is cut off, the segments scroll horizontally and keep the selected pill in view, TalkBack reads the hero as one sentence (name, summary, role, connected, trust days) and each stat as "label: count".
- **Source:** redesign. **Status:** TODO

## 4zzzzzzzzzzzzzzzzzz. Hub "ledger" redesign (HUBL, 2026-10-20; see `docs/ui/hub-review-and-redesign-2026-10-20.md`)

Built and compiled, never run on a device. Supersedes the look checked by HUBV-01/02 (HUBV stays valid for motion and modes).

### HUBL-01 — No rounded surfaces left
- **Steps:** open every Hub section (News, People, Departments, Groups), the person sheet, the status page, the news reader and composer.
- **Pass:** no pill, circle or large-radius card anywhere; corners are 2 to 4 dp; rows are separated by hairlines.
- **Source:** ledger redesign. **Status:** TODO

### HUBL-02 — Text tabs
- **Steps:** tap each tab; narrow the window; use the largest font.
- **Pass:** the underline glides to the tapped tab, the News unread count is a small square, the row scrolls and keeps the selected tab in view.
- **Source:** ledger redesign. **Status:** TODO

### HUBL-03 — Masthead and tick meter
- **Steps:** open the Hub with a lease of more than 7 days, 7 days or fewer, and ended.
- **Pass:** ticks fill proportionally (one per day of 30), green / amber / red with the days text, the three counts open their section, the square status marker pulses only while connected.
- **Source:** ledger redesign. **Status:** TODO

### HUBL-04 — Ruled rows and edges
- **Steps:** scroll People and Departments; open News with unread and pinned items.
- **Pass:** square marks, inset rules under the text, a 3 dp edge on unread / pinned / your department, nothing clipped.
- **Source:** ledger redesign. **Status:** TODO

### HUBL-05 — Modes
- **Steps:** repeat HUBL-01..04 with reduced motion, minimal chrome and ultra low UI.
- **Pass:** no movement or gradient in the reduced modes; shapes and rules identical.
- **Source:** ledger redesign. **Status:** TODO

### HUBL-06 — Dark and light
- **Steps:** switch theme on each section.
- **Pass:** hairlines, edges and tone colours stay visible in both; the amber tone is readable on light.
- **Source:** ledger redesign. **Status:** TODO

### HUBL-07 — Touch targets and screen reader
- **Steps:** TalkBack on tabs, masthead, stat cells, rows.
- **Pass:** every target at least 48 dp, the masthead reads as one sentence, stat cells read "label: count".
- **Source:** ledger redesign. **Status:** TODO

### HUBL-08 — Owner look and feel
- **Steps:** run `tools\flash-gradle.cmd :desktop:run` after closing every running Flash.exe, look at the Hub.
- **Pass:** the owner confirms it no longer looks round and generic; otherwise record what to change.
- **Source:** ledger redesign. **Status:** TODO


### CHATFIX-01..08 and HUBFIX-01..09 - chat / chat list / Hub review fixes (2026-10-21, working tree, not committed)
Source: `logs/progress.md` 2026-10-21. Unit-tested only; every item `Status: TODO`.
- **CHATFIX-01** Two-pane (tablet or desktop): type a note to Alice without sending, tap Bob. Pass: Bob's composer is empty, Alice's note is back when you reopen Alice, nothing was sent to Bob.
- **CHATFIX-02** Type in a chat, press Back, reopen. Pass: the draft is there (also after a force-stop).
- **CHATFIX-03** Tap the pinned banner and a result in Shared content (long thread). Pass: the list scrolls to that message and it pulses (not the mirrored position).
- **CHATFIX-04** Write a long message for 20 s. Pass: the peer still sees "typing..." throughout; it clears when you press Back.
- **CHATFIX-05** Paste 5 000 characters. Pass: the first 4 000 appear; no emoji cut in half.
- **CHATFIX-06** Reply to a file or a photo. Pass: the peer's quote reads "Attachment", not blank.
- **CHATFIX-07** Open the message menu, delete the message for everyone from the other device. Pass: the menu closes.
- **CHATFIX-08** In-chat search, scope Messages, a word that is only in a file name. Pass: no hit; All still finds it.
- **HUBFIX-01** Fresh start, open Hub > People. Pass: colleagues are listed without typing a search.
- **HUBFIX-02** Open an announcement, switch to Chats and back. Pass: the announcement, search text, People filter and scroll position are still there.
- **HUBFIX-03** Tap the Hub tab while on it. Pass: first tap scrolls to the top; a second tap at the top goes to News (also on Windows).
- **HUBFIX-04** Scroll a News list down and up. Pass: cards do not fade in again.
- **HUBFIX-05** Archived > search > Back. Pass: search closes, you stay in Archived; searching there shows only archived chats' hits; after closing, the scope chip is All.
- **HUBFIX-06** Select 3 chats on a 360 dp phone. Pass: the count is readable.
- **HUBFIX-07** A group file transfer on a sender (all pieces verified) and a receiver with pieces in flight. Pass: the sender's piece map is still; the receiver's blocks pulse; profile the screen and compare the GPU cost with the old build.
- **HUBFIX-08** Two active transfers. Pass: the progress shimmer is smooth and no heavier than before.
- **HUBFIX-09** Segment underline sits exactly under the selected label (claim 9 of the review was not changed because it could not be proved by reading).

### CHATFIX-09..16 - open-items H-16..H-26 follow-ups (2026-10-21, working tree, not committed)
Source: `docs/plans/OPEN-ITEMS-TRACKER-2026-10-21.md`. Unit-tested only; every item `Status: TODO`.
- **CHATFIX-09** (H-16) Tablet/desktop, Hub tab: open a colleague. Pass: the Hub stays in the list pane, the chat opens in the detail pane, Back/Esc return to the Hub unchanged (scroll and segment kept).
- **CHATFIX-10** (H-17) Long-press an attachment message, then tap other attachment messages. Pass: taps select/deselect, the viewer does not open until selection ends.
- **CHATFIX-11** (H-18) An undownloaded voice note. Pass: a download control is offered and the note plays after it finishes.
- **CHATFIX-12** (H-19) Swipe-to-reply on a bubble with an image. Pass: no stutter; the reply badge follows the finger (measure frame times if it stutters).
- **CHATFIX-13** (H-20) Tap the same search hit twice (with scrolling away in between). Pass: it jumps and pulses both times.
- **CHATFIX-14** (H-22, H-23, H-25) Ultra-low motion/bubble setting; shared-content Audio tab with a file not on the device; piece map on a LOW tier. Pass: bubble corners and ripple match, Play is disabled with a download hint, the piece map shows the text view.
- **CHATFIX-15** (H-26) Tap a reaction rapidly 10 times on a slow link. Pass: the final state matches the number of taps parity and survives a reconnect.
- **CHATFIX-16** (H-26) In-chat search with hits that shrink after a delete. Pass: the counter never reads "12 / 2".
## 4zzzzzzzzzzzzzzzzz. Cancel, error, resume ↔ notifications (CNCL, 2026-10-20; see `docs/audit/2026-10-20-cancel-error-resume-notification-audit.md`)

Static audit only: **nothing here has been run**, and none of the B-* findings has been reproduced on a device. Run the cases
that cover a defect *after* it is fixed, to prove the fix; `CNCL-01/04/12` are also worth running on the current build to
confirm the audit's reading of the code.

### CNCL-01 — A cancelled send is not re-sent by tapping the chat bubble
- **Setup:** two paired phones, both in the chat. Attach a 20 MB file from A, and cancel it from the Transfers tab while it is
  still transferring (or after it failed).
- **Steps:** wait for B's row to settle, then tap the file bubble on **A**.
- **Pass:** nothing goes on the wire (no `XFER`, no `FILE_START`, no new transfer row on B); the bubble's status reads
  Cancelled/Stopped, not "Failed … tap to retry", and offers no Retry badge.
- **Source:** B-01 (`resumeTransfer` relaunches a Cancelled send, `RealFlashTransferRepository.kt:770`; the bubble maps
  Cancelled→Failed on every host). **Status:** TODO

### CNCL-02 — Android's dataSync timeout pauses a 1:1 transfer instead of cancelling it
- **Setup:** a long 1:1 transfer (a 5 GB+ file over a slow link, or throttle with `adb shell tc`), phone foreground service
  running (transfers tab open, then backgrounded).
- **Steps:** trigger `onTimeout`. If the device exposes it, `adb shell device_config put activity_manager
  data_sync_fgs_timeout_duration 60000` (API 35; not on every release build) and wait; otherwise this needs a real 6-hour run.
- **Pass:** the row becomes Paused with "Paused by Android. Tap Resume to continue." (not Cancelled; fixed in code 2026-10-21, a
  1:1 row does not restart by itself), the done-set is kept, and Resume continues from where it stopped. Today the code cancels it (`FlashBackgroundService.onTimeout` →
  `TimeoutStopPlan.toCancel`).
- **Source:** B-02. **Status:** TODO

### CNCL-03 — A late PAUSE/CANCEL cannot rewrite a finished transfer
- **Setup:** two phones, a 50 MB file.
- **Steps:** on the receiver, tap Pause repeatedly in the last half second while the progress sits at 99–100 %; repeat 10×. Also
  tap Cancel right as the completion notification appears.
- **Pass:** once a row is Completed it stays Completed (History), the sender and receiver agree, and no notification says "paused"
  for a finished file.
- **Source:** B-03 (`onRemoteTransferControl` has no terminal-state guard). **Status:** TODO

### CNCL-04 — Group cancel says and does the same thing on every surface
- **Setup:** a 3-member v2 group, swarm on, a 50 MB file from A.
- **Steps:** while A's file is still uploading (the notification's button reads "Cancel"), press it. Then repeat with a plain 1:1
  send from the Transfers tab.
- **Pass (fix 2026-10-21: the notification has no Cancel for a group file's origin; the in-app confirmed cancel remains):** the group case either confirms or is labelled "Cancel for everyone" (before the fix it destroyed the file for all members with
  no confirmation); the 1:1 case says plain "Cancel" (today it asks "Cancel for everyone?"). After a group cancel, B and C show a
  row that says who cancelled (see CNCL-14), not a silent disappearance.
- **Source:** B-04 (`FlashNotificationManager.kt:239-240` vs `SwarmHostBinding.kt:168-175`; `FlashTransfersScreen.kt:315`). **Status:** TODO

### CNCL-05 — Cancelled and declined files do not read as failures
- **Setup:** two phones. Send a file, cancel mid-flight (both directions); send another and decline it; take a call that fails.
- **Steps:** open the Transfers tab and the chat bubbles for each.
- **Pass:** all three surfaces use one vocabulary (Cancelled / Declined / Failed) and the cancelled bubble shows no Retry.
- **Source:** B-05 (`FlashFileTransferStatus` has no Cancelled member; `TransfersUiMapper.kt:38-39`). **Status:** TODO

### CNCL-06 — No dead Retry (fixed in code 2026-10-21 for the hub notification; the 1:1 failed-receive part is still open)
- **Setup:** a hub-linked 1:1 file that fails for a reason a retry cannot change (e.g. above the hub's `maxFileBytes`), and a 1:1
  receive that fails on the receiver only (disk full).
- **Steps:** press Retry on the failed-transfer notification for each; then press Retry on the 1:1 failed receive while the sender
  is closed.
- **Pass:** the hub row's notification has no Retry (or the Retry does something and says so); the 1:1 retry either restarts the
  transfer or returns to Failed with a sentence within a bounded time — it must not sit at "Downloading" with no session.
- **Source:** B-06 (`showTransferFailed` always adds Retry; `HubFileBinding.resume` no-ops on FAILED). **Status:** TODO

### CNCL-07 — A waiting transfer does not leave a frozen progress notification
- **Setup:** swarm on, a 200 MB group file from A; hub file for the second half.
- **Steps:** while it transfers, take the only other holder offline (swarm case) / disable both Wi-Fi and data (hub case) and
  watch the notification.
- **Pass:** the ongoing progress notification is replaced or cleared when the row becomes Queued; no permanent progress bar at a
  stale percentage with a Cancel button that no longer describes the state.
- **Source:** B-07 (`handleTransfersChanged` has `else -> Unit` for Queued). **Status:** TODO

### CNCL-08 — A hub transfer that never progresses eventually says so
- **Setup:** hub file with a network that fails every attempt (e.g. block the hub host in the router, or point the pinned hub at an
  unreachable address in a test profile).
- **Steps:** start the transfer and leave it for 30+ minutes.
- **Pass:** the row ends Failed with a reason and a Retry that works (today it retries for ever at a 10-minute cap and never
  fails).
- **Source:** B-08 (`HubFileBinding.runUntilSettled`). **Status:** TODO

### CNCL-09 — A call notification can always be dismissed
- **Setup:** phone receiving a call from the desktop.
- **Steps:** while it rings, force-stop the app from Settings (`adb shell am force-stop com.transfer.flash`), then tap Decline and
  Hang up on the notification.
- **Pass:** the notification goes away (or its buttons end the call); nothing remains on screen that the user cannot dismiss.
- **Source:** B-09 (`FlashCallActionReceiver` returns when the engine is gone; `FlashCallService` never cancels on that path). **Status:** TODO

### CNCL-10 — Cancelling from the notification always ends in a visible result
- **Setup:** a transfer in flight from the notification's Cancel button.
- **Steps:** press Cancel from the notification; then repeat after removing the row first (Clear history with a live row).
- **Pass:** the Transfers tab shows the row Cancelled in both cases; when the row is unknown the user gets a sentence/toast, not
  silence while the sender keeps streaming.
- **Source:** B-10, B-18 (notification cleared before the work; failures only logged; `cancelTransfer` skips the peer when the row
  is missing). **Status:** TODO

### CNCL-11 — A killed app comes back with its interrupted transfers
- **Setup:** a 200 MB 1:1 send and a 200 MB swarm receive, each at ~50 %.
- **Steps:** `adb shell am force-stop com.transfer.flash`, reopen the app, open Transfers.
- **Pass:** the interrupted rows are present (Paused or Failed with "Interrupted — tap to resume"), Resume continues from the
  persisted done-set, and completed transfers from the previous session are still in History. Today the list starts empty
  (`_activeTransfers` is memory-only; `TransferDao` has no list query).
- **Source:** B-11. **Status:** TODO

### CNCL-12 — Every cancel/decline message is a sentence
- **Setup:** cancel a send from A; cancel a receive on B; decline an offer; let the Android timeout fire.
- **Steps:** read the Transfers row and the notification body on both devices.
- **Pass:** no raw internal token appears (`cancelled by receiver`, `cancelled by sender`, `paused by receiver`, `declined`,
  `waiting for receiver to accept`); each reads as a sentence naming the peer.
- **Source:** B-12. **Status:** TODO

### CNCL-13 — A receiver's refusal reaches the sender
- **Setup:** B with less free space than the file needs (or a session ceiling already reached).
- **Steps:** A sends a file larger than B's free space.
- **Pass:** A's row fails with B's own sentence ("Not enough free space …") rather than a timeout/"not responding"; B records the
  refusal. Today `ReceiveEvent.Rejected` is only logged.
- **Source:** B-15. **Status:** TODO

### CNCL-14 — A group file shows why it stopped
- **Setup:** 3-member group, swarm on.
- **Steps:** (a) A cancels the file from the bubble; (b) A deletes the message for everyone; (c) let a receiver's copy expire.
- **Pass:** the three cases read differently ("Cancelled by A", "Deleted by A", an expiry line), not all as a bare "Cancelled".
- **Source:** B-19 (`SwarmDriver` drops the tombstone reason; `TransferFailureText.cancelledBy/deletedBy` have no caller). **Status:** TODO


### CNCL-15 — A "paused by Android" 1:1 row resumes by itself when the service returns (open-items C-02)
- **Setup:** a long 1:1 transfer in the background; make the dataSync timeout fire (see CNCL-02) so the row is Paused with "Paused by Android".
- **Steps:** bring Flash to the foreground so the foreground service starts again. Also pause one row by hand and repeat.
- **Pass:** the system-paused row continues from its done-set without a tap; the hand-paused row stays Paused. **Source:** C-02 (`ae91f59b`, `resumeSystemPaused`). **Status:** TODO

### CNCL-16 — Desktop toast: Accept / Decline / Retry (C-06)
- **Setup:** Windows app minimised or behind another window; a phone sends a file; separately make a desktop send fail.
- **Steps:** the offer toast appears bottom-right; press Accept on one offer and Decline on another; press Retry on a failed-send toast; leave a failure toast alone for 30 s.
- **Pass:** Accept starts the receive, Decline cancels it on the sender with a sentence, Retry restarts the send, the failure toast disappears by itself, offers stay until answered, nothing steals focus, and nothing shows while Flash is in front. **Source:** C-06 (`2225fe3c`). **Status:** TODO

### CNCL-17 — A hub upload older than 24 h fails with a sentence and can be retried (C-07)
- **Setup:** a hub-linked 1:1 upload interrupted (peer offline / hub unreachable) for more than 24 h, then the app reopened (or a clock set forward in a test build).
- **Pass:** the row reads "the upload window ended" (Failed), Retry starts a fresh upload and the chat message returns to Pending; a download whose ticket expired fails with the hub's not-found sentence. **Source:** C-07 (`91b0c69f`, ADR-220). **Status:** TODO

### CNCL-18 — A retried receive with no sender fails again within 30 s (C-08)
- **Setup:** a failed 1:1 receive; close Flash on the sender.
- **Steps:** press Retry on the receiver.
- **Pass:** within about 30 s the row returns to Failed with "the sender did not resume" instead of sitting at Downloading. **Source:** C-08. **Status:** TODO

### CNCL-19 — Dismiss, Clear and 30-day history survive a restart (C-09, C-05, C-10)
- **Setup:** one Failed, one Cancelled and one Paused 1:1 row, plus one running at ~50 %.
- **Steps:** dismiss the Cancelled row, `adb shell am force-stop com.transfer.flash`, reopen, open Transfers. Later set the phone date 31 days ahead and reopen.
- **Pass:** the dismissed row stays gone; Failed and Paused rows are back, the running one is Failed with "Flash was closed while this was transferring. Tap Retry to continue."; no notification storm on start; rows older than 30 days are gone. **Source:** C-09/C-05 (`3df0bfa5`, Room step 20; supersedes the "today the list starts empty" part of CNCL-11). For desktop, see DESK-RESUME-01. **Status:** TODO

### CNCL-20 — Receiver's refusal names its reason on the sender (C-11)
- **Setup:** B with a full storage / a session ceiling reached / a write error.
- **Pass:** A's row fails with B's sentence ("busy", "refused the file", "not enough storage") and Retry is offered; an old build as B still behaves as before (cancel without reason). **Source:** C-11 (`3e828b8b`, ADR-221, `docs/protocol.md`). Not built: a Failed row on the refusing device. **Status:** TODO

## 4zzzzzzzzzzzzzzzzzzz. Brutal code review fixes (BRUT, 2026-10-21; see `docs/audit/2026-10-21-brutal-code-review.md`)

- **BRUT-01 (F8, Windows):** Settings -> Storage, set Save location to a folder that holds an unrelated file (e.g. a test `Downloads` copy), receive one file, tap "Clear received files". Pass: only the received file goes, the unrelated file stays, and the size shown in the confirmation matches. Also on the default `~/FlashReceived`: everything inside goes. Source: F8. Status: TODO
- **BRUT-02 (F1):** search a word that appears in a message text that has an attachment whose name does not contain it. Pass: one message hit, nothing under Files or Media. Source: F1. Status: TODO
- **BRUT-03 (F5):** hub console as a department head on a hub with more than 500 enrolled devices. Pass: the overview counts match the department roster. Source: F5. Status: TODO
- **BRUT-04 (F9):** receive a 100 MB file over a slow link on both hosts. Pass: no growth in allocation rate, file hash verifies. Source: F9. Status: TODO

## 4zzzzzzzzzzzzzzzzzzzz. Server & Hub internals audit (SRVHUB, 2026-10-21; see `docs/audit/2026-10-21-server-hub-internals-audit.md`)

Most of these are cheapest as JVM tests in `:server:test`, not as phone tests. Each one is the test named in the audit's §3 for that finding; none was run, so each also stands as a device/console check where the row says so. The owner's answers to the audit's five questions (ADR-222) are the expected behaviour each Pass line now describes.

### SRVHUB-01 — `/directory/people` pages past one page (DIR-01)
- **Setup:** a hub with 250 members (`limit = 100`), or an org of 600 with `limit = 500`.
- **Steps:** `GET /api/v1/directory/people?limit=100`, follow `nextCursor` until it is `null`; then in the app, mark a colleague at position 120 (250-member org) or 600 (600-member org) online and open a chat with them.
- **Pass:** the three pages hold 100 + 100 + 50 distinct people and their union equals the full sorted list; the chat header shows that colleague as online. Today: page 2 is empty and the colleague reads Offline for ever. **Source:** DIR-01. **Status:** AUTOMATED PASS 2026-10-21 (`DirectoryPrivacyTest` walk of 1,203 people at three page sizes, `DirectoryPrivacyClientTest` for the 500-person page; the real app showing a colleague past position 500 online is still owed)

### SRVHUB-02 — A sealed mailbox row that cannot be opened does not block the queue (RLY-01)
- **Setup:** a hub with queued messages for one device; stop it (and back up `data.key`), remove or replace `data.key` in the data dir, start it again.
- **Steps:** reconnect that device; send it a new message from another device; inspect the mailbox table.
- **Pass:** the unreadable rows are still present but marked `undeliverable_reason` and skipped; their senders get `FLASH_QUEUE_STATE state=DROPPED`; the new message arrives in the same connection; the log/metric names the count (8-character device id only); the rows disappear with the normal 7-day TTL. Today: the device gets nothing until the TTL expires and no sender is told. **Source:** RLY-01, ADR-222 decision 4. **Status:** AUTOMATED PASS 2026-10-21 (`MailboxQuarantineTest` with a real router drain; the real-hub run with a replaced `data.key` and a device is still owed)

### SRVHUB-03 — Two admins writing at the same time cannot duplicate a `seq` or lose an edit (ANN-01)
- **Setup:** two console sessions; or two `POST /api/v1/announcements` in parallel with `curl` (also with the same `clientRequestId`), and two `PUT`s of one announcement with the same `expectedSeq`.
- **Pass:** every created announcement has a distinct `seq` (check `SELECT seq, COUNT(*) FROM announcement GROUP BY seq HAVING COUNT(*) > 1`, no rows); exactly one of the two `PUT`s succeeds and the other answers `409`; one `clientRequestId` yields one announcement; a 4th pin answers `ERR_PIN_LIMIT` on both a device and a console route, with the **same** status code. **Source:** ANN-01. **Status:** AUTOMATED PASS 2026-10-21 (`AnnouncementStoreConcurrencyTest`, racing threads on a WAL file database, mutation-checked; the two-admins-in-the-console device run is still owed)

### SRVHUB-04 — A department move takes effect within seconds (DEV-01)
- **Setup:** an enrolled device in department A; a department-scoped announcement for A and one for B.
- **Steps:** as org admin, move the device to B in the console; do not re-enrol, renew or restart anything.
- **Pass:** the device is kicked and reconnects by itself, B's announcement reaches it and A's stops, the Hub tab puts it in B, and the log shows one kick and one re-handshake. Today: nothing changes until the certificate is renewed. **Source:** DEV-01, ADR-222 decision 3. **Status:** AUTOMATED PASS 2026-10-21 (`RegistryPrincipalTest`, `AdminConsoleApiTest` move test with a real router; the device run through a real client, the announcement scope and the Hub tab are still owed)

### SRVHUB-05 — A console edit keeps an announcement's expiry (ANN-02)
- **Setup:** an announcement created through the API (or the new console field) with `expiresAtMs = now + 10 min`.
- **Steps:** fix a typo in its body in the console; wait past the expiry; reopen the Hub tab and the console. Then repeat with "Remove expiry" instead of a typo fix.
- **Pass:** after the typo fix it still disappears at the expiry; after "Remove expiry" it stays. Today: every edit clears `expires_at` and it stays for ever. **Source:** ANN-02, ADR-222 decision 6. **Status:** AUTOMATED PASS 2026-10-21 (`AnnouncementRoutesTest.anEditKeepsTheExpiryUnlessItIsClearedOnPurpose`, mutation-checked; the console form itself, expiry field and "No expiry" box, still needs an eyes-on check in a browser)

### SRVHUB-06 — A hidden department's removed member does not leak (DIR-02)
- **Setup:** a hidden department with one member; a second device outside it.
- **Steps:** remove the member (revoke or delete); let the outsider's app run a `/directory/sync`; inspect its response (or the app's People list).
- **Pass:** the outsider's `removedDeviceIds` and `removedDepartmentIds` carry neither the device id nor the department id; an org admin's sync does. **Source:** DIR-02. **Status:** AUTOMATED PASS 2026-10-21 (`DirectoryTombstoneTest`; the real two-device run is still owed)

### SRVHUB-07 — A re-enrolled device appears in the directory again (DIR-03)
- **Setup:** device X enrolled; note it in a peer's People list.
- **Steps:** revoke X, unrevoke it, enrol it again with an invite (same device id); let the peer sync twice.
- **Pass:** X is listed in both syncs and is never deleted from the peer's directory; `removedDeviceIds` no longer names it. Today: it is deleted on every sync. **Source:** DIR-03. **Status:** AUTOMATED PASS 2026-10-21 (`DirectoryTombstoneTest`, `OrgDirectorySyncTest` DIR-03; the real revoke / unrevoke / re-enrol run is still owed)

### SRVHUB-08 — A hub restart does not lock out an office (AUTH-01)
- **Setup:** 50 devices behind one NAT/reverse proxy (or a load test that signs in 50 times from one address).
- **Steps:** restart the hub; watch the clients.
- **Pass:** every device signs in again within a minute, `/auth/verify` is limited per device rather than per IP, and no device shows the sign-in failure sentence. Today: about 15 per burst, then one per 2 s, so 50 devices take over a minute and the throttled ones show an auth failure. **Source:** AUTH-01, ADR-222 decision 5. **Status:** AUTOMATED PASS 2026-10-21 (`AuthVerifyRateLimitTest`; the real restart with 50 devices behind one address is still owed)

### SRVHUB-09 — One sender cannot flood a large group (RLY-02)
- **Setup:** a group of 100 members, all online; one member scripted to send 64 KiB frames at 60 frames/s.
- **Steps:** run it for 30 s; watch the hub's egress and CPU.
- **Pass:** the hub answers `ERR_RATE_LIMIT` on the byte budget before its uplink saturates and the other members stay responsive. Today: no byte budget exists. **Source:** RLY-02. **Status:** AUTOMATED PASS 2026-10-22 (`RelayByteBudgetTest`; the real 100-member flood with a measured uplink is still owed)

### SRVHUB-10 — A hub restart during a transfer costs one sign-in, not many (CLI-01, CLI-02)
- **Setup:** a device uploading a multi-chunk hub file while the 15 s presence poll and a directory sync run.
- **Steps:** restart the hub mid-upload.
- **Pass:** one `POST /auth/verify` per device (check the hub log), the upload resumes within seconds, and no screen freezes without an error. Today: one sign-in per concurrent 401, serialised, and the mutex is held across the network calls. **Source:** CLI-01/CLI-02. **Status:** PARTIAL 2026-10-22 (single-flight refresh and jitter, and a bounded sign-in, unit-tested in `HubSessionTest`; a real hub restart during a transfer is still owed)

### SRVHUB-11 — `/health` answers while the hub is busy (OPS-01)
- **Setup:** a full directory sync of 20,000 members plus a hub file transfer.
- **Steps:** hit `/health` and `/health/detail` ten times a second during it.
- **Pass:** every answer is under 1 s (the Docker `HEALTHCHECK` does not time out). Today: blocking pool calls with a 5 s `busy_timeout` behind them. **Source:** OPS-01. **Status:** AUTOMATED PASS 2026-10-22 (`CachedMailboxStatsTest`; `/health` under a real 20,000-member sync is still owed)

### SRVHUB-12 — A recipient reading an unfinished blob gets a retryable answer (FL-01)
- **Setup:** create a file, upload some chunks but do not `complete`; then `GET /api/v1/files/{id}/chunks/0` as a **recipient** (not the sender) and as the sender.
- **Pass:** the recipient gets `409 NOT_READY` and the app retries instead of failing and deleting its partial download; the sender's answer is unchanged. Today: the recipient gets `404`, which the client treats as permanent. Not reachable through the app's own flow (the ticket is sent only after `complete`). **Source:** FL-01. **Status:** AUTOMATED PASS 2026-10-22 (`FileStoreTest`, `FileRoutesTest`, `E2eHubFileTransferContractTest`; a phone downloading a really unfinished file is still owed)

### SRVHUB-13 — A 300-member organisation syncs through the real client (DIR-04)
- **Setup:** a real Ktor hub (in `:server:test`, or a local instance) with 300 enrolled members; a real `RealEnterpriseDirectoryClient` pointed at it; an `OrgDirectorySync` with a real DAO.
- **Steps:** run one `syncOnce`; repeat with 1,000 members and with a device in 20 groups (last page carrying rosters).
- **Pass:** 300 (and 1,000) members are stored, `HubSyncStatus` is not `FAILED`, and no page is refused; every response stays under the documented bound (`MAX_DIRECTORY_SYNC_BODY_BYTES`, 2 MiB after ADR-222) and under the byte budget the server targets. Today: the first page is ≈ 288 KB and the client's 64 KiB guard turns it into `ServerError(200, "Malformed directory sync response")`, so nothing lands. **Source:** DIR-04, ADR-222 decision 1. **Status:** AUTOMATED PASS 2026-10-21 (server unit + `E2eDirectorySyncSizeTest` through the real route and real client + `OrgDirectorySyncTest`; a `syncOnce` with a real DAO against a real hub and a device run are still owed)

### SRVHUB-14 — A truncated roster list does not delete groups the device is still in (DIR-05)
- **Setup:** a device that is a member of three hub groups; force `MAX_ROSTERS_PER_SYNC` to 2 (test build).
- **Steps:** run a sync; then remove one of the two delivered groups so the third would be delivered; sync again.
- **Pass:** the response says it was truncated (`rostersTruncated`, once implemented), the third group's stored roster survives, and the device never silently drops a group it still belongs to. Today: the client replaces its set, so the third group vanishes as if it had left it. **Source:** DIR-05, ADR-222 decision 1. **Status:** AUTOMATED PASS 2026-10-21 (server unit + `E2eDirectorySyncSizeTest` through the real route and real client + `OrgDirectorySyncTest`; a `syncOnce` with a real DAO against a real hub and a device run are still owed)

### SRVHUB-15 — The device certificate lifetime is 30 days and adjustable (ADR-222 decision 2)
- **Setup:** a hub started with `FLASH_DEVICE_CERT_VALIDITY_DAYS=30` (and once with `=90`), a delegation issued for 90 days, and an enrolled device.
- **Steps:** enrol the device; read `validTo - validFrom` from its certificate; restart the hub with a delegation that expires in 10 days and enrol again; restart with `FLASH_DEVICE_CERT_VALIDITY_DAYS=0` and `=400`.
- **Pass:** the certificate is 30 days (and 90 days when asked); the leaf never outlives its delegation (SEC-18) and the hub logs a startup warning when the delegation is shorter than lifetime + grace; out-of-range values are refused with a message naming the setting; a client on the current build renews without any client change (the renewal window scales: 3 days of a 30-day certificate, not 1). **Source:** ADR-222 decision 2. **Status:** AUTOMATED PASS 2026-10-21 (`CertificateLifetimeTest`: lifetime, delegation clamp, scaled renewal windows, overrides, old-client window, startup warning; a hub run with a real client renewing is still owed)

### SRVHUB-16 — Announcement expiry is a tri-state on the wire (ADR-222 decision 6)
- **Setup:** an announcement with `expiresAtMs` set; `curl` or a test client.
- **Steps:** `PUT` with only `title`/`body`; `PUT` with `expiresAtMs: null` and `clearExpiry: false`; `PUT` with `expiresAtMs: null` and `clearExpiry: true`; `PUT` with both `expiresAtMs` and `clearExpiry: true`.
- **Pass:** the first two leave the expiry unchanged, the third clears it, the fourth answers `400` naming the conflict. **Source:** ADR-222 decision 6. **Status:** AUTOMATED PASS 2026-10-21 (route test above + `server/admin-ui-tests/announcements.test.mjs` for the composer rules)

## 4zzzzzzzzzzzzzzzzzzzzz. Brutal code review, round 2 (RVW22, 2026-10-22; see `docs/audit/2026-10-22-brutal-code-review.md`)

All four are automated-green already (§3 of the audit); each stands as the real-device / real-hub check the fix still owes. `F1`/`F2` are server-side, so they are cheapest against the test hub with `curl` plus one phone; `F3`/`F4` need the app.

### RVW22-01 — Quarantined mailbox rows no longer lock a device out (F1, ADR-223)
- **Setup:** the test hub, two enrolled devices (A and B), `MailboxQueue` reachable (B offline). Follow `SRVHUB-02` to create quarantined rows for B (stop the hub, replace `data.key`, start it, send B a few messages from A).
- **Steps:** send B messages from A until B's deliverable count is near 1,000 (script `curl`, 40-byte bodies), then bring B online and send one more.
- **Pass:** `SELECT COUNT(*) FROM mailbox_envelopes WHERE undeliverable_reason IS NOT NULL` is non-zero, the hub never answers `ERR_QUOTA_EXCEEDED` for B while its unreadable rows are the reason it was full, and B receives the last message on reconnect. Before ADR-223 B was refused for the whole 7-day TTL. **Source:** F1, ADR-223. **Status:** TODO (unit tests: `MailboxQuarantineTest`, mutation-checked; the 1,000-row rehearsal on a real hub is owed)

### RVW22-02 — A colleague whose name contains `|` pages once (F2)
- **Setup:** a hub with 3+ members, one of them named `Alice | Ops`; the phone's People list ordered by name so the bar-named person is on page 2 (set `limit=2` in the request, or use an org large enough to page on the phone).
- **Steps:** walk the People list to the end on the phone; in parallel `GET /api/v1/directory/people?limit=2` with `curl` and follow `nextCursor` to `null`.
- **Pass:** `Alice | Ops` appears exactly once in the walk, the walk terminates (`nextCursor` becomes `null`), no request answers `400`, and the phone's list does not re-fetch the same page for ever. A cursor issued by the previous build is still accepted once (legacy parse). **Source:** F2. **Status:** TODO (unit tests: `DirectoryPrivacyTest`, mutation-checked; the phone walk and a real hub upgrade with a cursor in flight are owed)

### RVW22-03 — A long-lived certificate renews instead of expiring (F4)
- **Setup:** a hub started with `FLASH_DEVICE_CERT_VALIDITY_DAYS=30` (30-day certificate: early window 3 days, grace 3 days by `RenewalPolicy`), one enrolled phone.
- **Steps:** (a) set the phone's clock forward so the certificate has 2 days left, open the app and watch the log; (b) set the clock to 2 days past `validTo` (still inside the 3-day grace), open the app again.
- **Pass:** in (a) the app renews by itself with no user action and the serial increments; in (b) it renews after a successful contact instead of showing `CERTIFICATE_INVALID`, and no "outside renewal window" line appears in the log before the request. With the old hardcoded 24 h/72 h windows (b) failed locally without touching the network. **Source:** F4. **Status:** TODO (unit tests: `CertChainTest`, `HubSessionTest`, mutation-checked; the clock-shifted device run against a real hub is owed. Note: the leaf may never outlive its delegation, so the hub's delegation must cover lifetime + grace — see the audit's fold in §F4)

### RVW22-04 — Abrupt drops do not starve the buffer pool (F3)
- **Setup:** a low-RAM phone (BelFone SCP810 or similar) receiving a 100 MB file from the desktop over Wi-Fi.
- **Steps:** during the transfer, force 10 drops mid-frame (turn the peer's Wi-Fi off, or kill the desktop app) with a reconnect between each; then transfer another 100 MB.
- **Pass:** throughput on the second transfer is within measurement noise of the first, the log shows no allocation/GC spike after the drops, and no `OutOfMemoryError`. Before the fix eight drops emptied the 16 KiB bucket for the life of the process. **Source:** F3. **Status:** TODO (unit test: `WebSocketCodecTest` pool-identity test, mutation-checked; the device measurement is owed — see the `MEAS-` series rule in §5)



### CONSOLE-BLK-01 — The admin console renders with a content blocker on (ERROR-746)
- **Setup:** Edge or Firefox with uBlock Origin (default lists incl. EasyPrivacy) enabled; the test hub redeployed with the build that renames `fingerprint.js` to `identicon.js`.
- **Steps:** open the hub's `/admin/ui/` (loopback 18444 or the console URL); sign in; open Devices and Security.
- **Pass:** the console renders (no blank page); the browser console shows no `ERR_BLOCKED_BY_CLIENT` for any `admin/ui/js/*` file; the Devices and Security pages show the small symmetric key picture.
- **Source:** ERROR-746, `server/admin-ui-tests/asset-names.test.mjs`.
- **Status:** TODO


### CONSOLE-KEY-01 — Replacing the browser key with a recovery code (ERROR-747)
- **Setup:** the test hub redeployed with this build; an administrator who already has a step-up key (made in another browser) and still has a recovery code.
- **Steps:** in a browser with no key, sign in and try an action that needs confirmation (add an administrator to a department). In the "Set up confirmation on this browser" dialog enter the authenticator code and submit; then paste a full recovery code (`ABCDE-FGHJK`).
- **Pass:** the first submit turns the box into "Recovery code" with the "needs a recovery code" message (no 8-character cut); the pasted code stays whole, the browser is registered, the action then asks for confirmation normally; Security shows one fewer recovery code. The link "Use a recovery code instead" / "Use the authenticator app instead" switches the box both ways.
- **Source:** ERROR-747.
- **Status:** TODO


### SHARE-FIT-01 — A desktop screen share fits the phone whole (ERROR-748)
- **Setup:** a phone (Android) and the Windows desktop app in a video call; this build on the phone.
- **Steps:** the desktop shares a full screen (16:9) or a window. Watch on the phone in portrait, then rotate to landscape; also end the share and check the normal camera picture; open the corner self-preview.
- **Pass:** in portrait the whole desktop picture is visible, centred, with black bars above and below and nothing cut off at the sides (title bar and taskbar both visible); in landscape the whole picture is visible with the correct proportions (circles are round); the camera picture of the other side still fills the screen when its orientation matches; no flicker or wrong size when the share starts and stops; the corner preview shows the whole camera picture with bars instead of a cropped one.
- **Source:** ERROR-748, ADR-102.
- **Status:** TODO

### FINISH-01 — A finished download leaves no "not finished" row or notification (ERROR-749)
- **Setup:** two phones (or phone + desktop) in a group; this build on the receiving phone; Flash's download folder reachable.
- **Steps:** (1) send a 1:1 file of about 100 MB, let it finish; (2) send the same kind of file to the group; (3) repeat (1) once with Wi-Fi switched off for a few seconds right at the end; (4) if you can, make the download folder unwritable at the end (fill the storage or revoke the folder) and send again.
- **Pass:** after each finish the Transfers row says Completed (or a clear Failed sentence in step 4, never "Downloading" or "Verifying" at 100%), and the notification is the finished/failed one, not the ongoing progress bar. logcat has `Receiver completed transferId=...` for (1)/(3), `SWARM: finalize root=... ok=true` for (2); in step 4 either `Sink flush failed` / `finalize threw` followed by a Failed row.
- **Also report:** whether the sender's row for the group file (step 2) still says "Sending 100%" after all members have it (known, by design; see ERROR-749).
- **Source:** ERROR-749.
- **Status:** TODO


## CONSOLE-DEPT-01 / CONSOLE-REV-01 (2026-10-22)
- **CONSOLE-DEPT-01:** after redeploy open Organization -> Departments, click a row. **Pass:** a drawer shows id, visibility, counts, administrators, members (with status badges) and groups; "Edit department" opens the edit dialog; Close leaves nothing changed; it fits a phone-width window. Source: progress 2026-10-22. Status: TODO
- **CONSOLE-REV-01:** revoke a test device, restore it, try to connect it with its old certificate, then enrol it with a new invite. **Pass:** old certificate refused after restore; new invite works; it has no groups or admin roles until re-added; console texts say so. Source: ERROR-750. Status: TODO


## HUBNAV-01 / HUBVOICE-01 (2026-10-22)
- **HUBNAV-01:** desktop, enrolled: open the Hub tab, open a colleague chat from it, click Chats in the sidebar, then click a chat with a new message. **Pass:** the list pane shows the chat list (Chats highlighted), not the Hub. Also with the Hub open and no chat open. Source: ERROR-751. Status: TODO
- **HUBVOICE-01:** a colleague (not paired) sends a voice note to a hub group and to you 1:1. **Pass:** it downloads and plays from the chat bubble with no Accept; with voice auto-download off, the badge shows Download and one tap downloads it. A file or video from the same person still waits for Accept. Source: ERROR-751. Status: TODO

## RVW22H-01..15 (2026-10-22) - comprehensive review, CRITICAL/HIGH fixes

All **Status: TODO**. Source: ERROR-752..758 and `docs/audit/2026-10-22-comprehensive-brutal-code-review.md`.

- **RVW22H-01 (PTT floor and recipients, F8 F9 F28):** three devices (two phones, one Windows) in one trusted group; two talk at nearly the same time, then stop. **Pass:** every listener ends on the same talker (the lower id), nobody is left "listening" after both stop, and logcat/log shows no audio sent to the local device or to an untrusted peer.
- **RVW22H-02 (PTT Windows clock, F7 F71):** Windows desktop receives a 30 s PTT burst. **Pass:** the session is not dropped by the heartbeat timeout while audio keeps arriving, and CPU stays calm (no per-packet burst).
- **RVW22H-03 (PTT playout, F26 F27):** Android phone listening; drop the Wi-Fi for 1-2 s mid-talk, then let PTT end. **Pass:** the gap fades to silence (no 50 Hz buzz) and ending PTT does not stall other PTT/UI actions for about a second.
- **RVW22H-04 (NSD legacy resolve, F20 F21):** Android 12 or older (API < 34), browse next to a peer that is switched off mid-resolve and one that restarts. **Pass:** log shows `NSD resolve timed out` or `resolve failed` followed by a retry; other peers still appear; the restarted peer comes back within about a minute.
- **RVW22H-05 (Bluetooth radio EOF, F22):** connected radio, switch it off. **Pass:** the link state goes to lost/waiting within a few seconds instead of staying Connected and silent; reconnect works.
- **RVW22H-06 (1:1 then group call overlay, F24):** end a 1:1 call and within 2 s start or join a group call. **Pass:** the group call UI stays; it is not cleared by the old call's teardown.
- **RVW22H-07 (Data Saver with heat, F25):** Data Saver on, a video call on a hot phone (or forced severe thermal state in a test build). **Pass:** incoming video is NOT decoded (receive cap 0), audio continues.
- **RVW22H-08 (call and group-video perf, F33 F69 F70):** profile a 4-person group video call for 60 s (Android Studio profiler or `dumpsys gfxinfo`). **Pass:** the call screen does not recompose per frame while a speaker pulses, janky frames are not worse than before, two entries for one peer show one main tile and no crash.
- **RVW22H-09 (file card tap, F29):** receive a file offer that is not downloaded; tap it. **Pass:** it downloads (Accept) and does not open an empty viewer; a Failed/Paused card resumes; a finished video plays.
- **RVW22H-10 (image grid selection, F30):** long-press an image in a grid, then tap other images. **Pass:** each tap toggles selection, a tap outside selection mode opens the viewer.
- **RVW22H-11 (swipe to reply, F31):** swipe a bubble to reply many times, quickly, in different chats. **Pass:** the reply targets the swiped message, the bubble always settles back to the centre, no stutter.
- **RVW22H-12 (video viewer URI change, F10):** open a video, go to the next video in the viewer. **Pass:** the new video loads and plays, controls (play, seek, mute) act on it.
- **RVW22H-13 (removed member and the outbox, F12):** in a group, send while a member is offline, remove that member, then bring them online. **Pass:** the member receives nothing new, the message does not stay "sending" for 24 h, it ends as Delivered (others got it).
- **RVW22H-14 (mailbox resend, F19, after redeploy):** hub: a recipient offline until a mailbox row expires without being swept, the sender resends. **Pass:** the resend is queued and delivered once the recipient connects.
- **RVW22H-15 (hub reconnects, F1 F3 F4 F14 F18):** enrolled phone switches hubs/URL and toggles Wi-Fi while messages are in flight. **Pass:** no message is lost or duplicated, a sealed message that arrives before its key is kept and shown later, only one relay socket is open at a time (log shows one connect).

## DESKTOP-ZORDER-01 (2026-10-23)
- **DESKTOP-ZORDER-01:** Windows desktop, wide (two-pane) and narrow (single-pane) window. (1) Cause an error message: create a group with an offline member, or connect by IP to a dead address. (2) Open a group, start verifying/pairing a device from it while on the Chats tab, and also from the Hub tab. **Pass:** the message appears above the sidebar and chat panes; the pairing card appears above everything and its Accept/Decline can be clicked; on the Nearby tab the pairing UI is still the screen's own. Also during an active call the card and a message are visible. Source: ERROR-810. Status: TODO


## SECAUD-01..15 (2026-10-23) — Security Audit Verification Tests (Critical & High Findings)

All **Status: TODO**. Source: ERROR-811..866 and `docs/audit/security-2026-10-22/REPORT.md`.

- **SECAUD-01 (TLS leaf-only certificate pinning, SEC-D02-01, ERROR-815):** Two test instances (A and B). Attacker presents a synthetic certificate chain where an intermediate or root certificate matches the pinned SHA-256 fingerprint, but the leaf certificate has an attacker-controlled keypair. **Pass:** Handshake is immediately aborted with `SSLPeerUnverifiedException` / `CertificateException`; connection fails closed; only leaf certificate (`chain[0]`) fingerprint is accepted. Status: TODO
- **SECAUD-02 (Inbound unsolicited connection rejects TOFU pin persistence, SEC-D02-02, ERROR-816):** Device A and unauthenticated stranger B on the same LAN. B initiates unsolicited TCP/TLS connection to A's WebSocket server on port 45822 without prior pairing. **Pass:** A does not persist B's certificate fingerprint to `PeerTrustPolicy` / SQLite database until explicit user approval or pairing ceremony completion. Status: TODO
- **SECAUD-03 (Pairing v2 symmetric manual SAS confirmation dialog enforcement, SEC-D03-01, ERROR-818):** Device A (initiator) and Device B (responder). Perform Pairing v2. B enters commitment code and reveals SAS. Observe A's UI. **Pass:** A displays an explicit "Confirm 6-digit SAS code matches peer" confirmation dialog requiring user tap, rather than automatically transitioning to CONFIRMED. Status: TODO
- **SECAUD-04 (Unicode Bidi and zero-width character sanitization, SEC-D04-01, ERROR-822):** Peer C sets display name containing Right-to-Left Override (`\u202E`), Left-to-Right Embedding (`\u202A`), or Zero-Width Space (`\u200B`), e.g. simulating `Alice [verified]`. Also send file named `report\u202Efdp.exe`. **Pass:** Bidi control characters and zero-width spaces are stripped/escaped; file extension is displayed honestly (`reportexe.pdf` or raw sanitized text); no spoofed verification badges or inverted extensions. Status: TODO
- **SECAUD-05 (Inbound 1:1 direct chat text ingestion trust gating, SEC-D05-01, ERROR-825):** Unpaired LAN stranger D sends a direct text message frame via WebSocket to Device A. **Pass:** Unpaired direct message is not inserted directly into the main message table; held in a quarantine / message request state or rejected until user explicitly trusts/accepts D. Status: TODO
- **SECAUD-06 (Legacy group catch-up author signature verification, SEC-D05-02, ERROR-826):** Group with members A, B, and attacker E. E sends a synthetic `SyncPush` payload containing forged message entities with author set to A. B receives the `SyncPush` from E. **Pass:** B rejects or verifies author cryptographic signatures on all historical batch entities; forged messages attributed to A are dropped. Status: TODO
- **SECAUD-07 (Group member-issued certificates verified against group admin public keys, SEC-D06-01, ERROR-830):** Non-admin group member F attempts to issue a member certificate for device G with substituted public key or vouch escalation. Device A receives member admission frame signed by F. **Pass:** A verifies certificate against the group's authorized admin signing key, rejecting any non-admin issued certificate or unauthorized role upgrade. Status: TODO
- **SECAUD-08 (Path traversal containment sentinel checks canonical destination root, SEC-D07-01, ERROR-833):** Desktop client with download directory containing a symlink or junction pointing to `%TEMP%` or `%USERPROFILE%`. Inbound transfer sends file relative path attempting to traverse through the pre-existing junction (`safe_link/../../target.txt`). **Pass:** File receiver evaluates canonical path of the output file against the canonical path of the root downloads directory, rejecting the transfer with `SecurityException` / `PathTraversalException`. Status: TODO
- **SECAUD-09 (Binary framing downgrade protection in FlashInboundRouter, SEC-D07-05, ERROR-836):** Attacker attempts to initiate file transfer using legacy unencrypted or unauthenticated framing when encrypted framing is negotiated. Send file chunks over unencrypted socket frame while transfer metadata indicates encryption. **Pass:** Receiver strictly enforces binary encrypted framing; aborts transfer; does not display misleading "Verified / Encrypted" badges on unencrypted streams. Status: TODO
- **SECAUD-10 (RosterGroupGate restricts swarm download and piece distribution, SEC-D08-01, ERROR-837):** Group has full members and a vouched-only / guest member H. H attempts to request swarm pieces or announce swarm availability for a group-restricted file. **Pass:** Swarm driver rejects piece requests from H; H is not served piece bitfields for group files. Status: TODO
- **SECAUD-11 (Automatic subnet sweep and gateway auto-probe do not persist TOFU pins, SEC-D10-01, ERROR-840):** Device on LAN initiates background subnet sweep or gateway probe. Inspect `PeerTrustPolicy` / SQLite certificate store after sweep encounters active IP addresses with TLS servers. **Pass:** Scanned host certificates are discarded unless an explicit pairing or interactive transfer is initiated by the user. Status: TODO
- **SECAUD-12 (Android MainActivity ACTION_OPEN_FILE intent caller validation, SEC-D11-01, ERROR-843):** Malicious third-party app on Android device crafts an explicit Intent with `ACTION_OPEN_FILE` and private FileProvider URI pointing to Flash internal data. Third-party app fires intent to `MainActivity`. **Pass:** Intent is rejected or validated against authorized package caller; no arbitrary internal URI resolution or grant forwarding. Status: TODO
- **SECAUD-13 (Desktop log sanitization scrubs sensitive message bodies, SEC-D13-01, ERROR-849):** Send and receive chat messages containing confidential text. Inspect `%USERPROFILE%\.flash\desktop.log` / `~/.local/share/flash/desktop.log`. **Pass:** Chat message bodies, authentication tokens, and private keys are scrubbed or replaced with `[REDACTED]` / length tokens. Status: TODO
- **SECAUD-14 (Local LAN peer verification validates peer certificates independently of hub operator, SEC-D27-01, ERROR-864):** Hub server operator compromises or alters directory statements mapping colleague device ID to an attacker TLS certificate. Attacker on LAN presents forged hub directory entry to connect to peer on LAN. **Pass:** Client verifies peer's certificate against the cryptographic organization root CA / enrollment delegation rather than unverified hub directory metadata alone. Status: TODO
- **SECAUD-15 (Linux key vault prompts for user passphrase when D-Bus Secret Service is absent, SEC-D01-01, ERROR-811):** Run Flash Desktop on Linux in headless/minimal environment where D-Bus Secret Service daemon is not running. Launch Flash. **Pass:** App prompts user for an encryption passphrase to derive vault master key via Argon2id / PBKDF2, rather than writing a cleartext `vault.key` alongside the encrypted database. Status: TODO

## SECAUD-16..21 (2026-10-23) — Security Audit, second tranche (Medium and Low)

All **Status: TODO**. Source: `docs/audit/security-2026-10-22/findings-ledger.md` (rows marked "tranche 2") and ADR-226.

- **SECAUD-16 (Windows second launch, SEC-D12-01 / D12-03):** On Windows start Flash, then start it again from a shortcut and with `--send <file>` (right-click Send). **Pass:** the first window comes to the front and the file is staged exactly as before; `app.port` has two lines (port, token) and a hand-made `echo ACTIVATE | nc 127.0.0.1 <port>` without the token does nothing. On Linux the state folder is `drwx------`. Status: TODO
- **SECAUD-17 (Invite hints, SEC-D10-03):** Join a group with a real invite from a phone on the same Wi-Fi (hints are `192.168.x.x:port`). **Pass:** the inviter is dialed from the hint and the join completes. Then paste an invite whose hint is `127.0.0.1:45822` or a public address: no dial in the log (`Skipping 1 address hint(s)`), the join waits for discovery. Status: TODO
- **SECAUD-18 (Typing and receipts, SEC-D05-03 / D05-04):** Two paired phones: typing indicator and the double tick still work both ways, in 1:1 and in a group. With a third, unpaired device on the LAN nothing it sends changes either. **Pass:** ticks and "typing…" as before; log shows no "Ignoring a delivery receipt" for the real peer. Status: TODO
- **SECAUD-19 (Backup rules, SEC-D13-02):** `adb shell bmgr backupnow com.transfer.flash` on a build with received files and swarm pieces, then inspect the transport archive (or run `adb shell dumpsys backup`). **Pass:** neither `files/swarm` nor `files/FlashReceived` is in the archive. Status: TODO
- **SECAUD-20 (Handshake admission, SEC-D24-01):** From a laptop open 100 TCP connections to the phone port 45822 and hold them silent. **Pass:** the phone keeps answering a normal chat from a paired peer; more than 16 held connections from the one address are closed; after the holder disconnects, new peers connect at once. Status: TODO
- **SECAUD-21 (Hub: mailbox share, step-up, tokens, SEC-D15-01 / D17-01 / D14-03):** On a test hub, (a) one enrolled device queues messages to an offline recipient until refused: the refusal comes before the whole mailbox is full and a second sender can still queue; (b) a console step-up approved in one browser session is refused when replayed from a second login; (c) a device that logs in more than 8 times keeps working, only its oldest sessions are dropped. **Pass:** all three as described. Status: TODO
- **SECAUD-22 (Pairing needs both devices, SEC-D03-01 / D03-06):** Start a pairing from the initiator. **Pass:** the initiator shows the code, the sentence "Accept only if <peer> shows the same code." and Accept/Decline (it does NOT sit on "Waiting for peer"); accepting on one device alone pairs nothing and the other side stays on its card; after accepting on the second device both reach Paired and each trusts the other. Repeat on Windows against Android. **Status: PASS 2026-11-08 (Android + Windows pairing; ERROR-1010/1013 resolved by the closeout fix)** - original run: on the 2.2.0 debug build (Infinix X6882B + Samsung SM-G986U1), the responder showed the code, the sentence and Accept/Decline, but the **initiator showed no consent card at all while the Nearby tab stayed open** (three attempts, 30 s window). Switching the initiator to Chats made its card appear; both cards then showed the same code (e.g. 392 367), both Accept actions were required, and both devices reached Paired and trusted each other. One-sided accept alone did not pair. Windows half not run. The trust property passes; the initiator UI step failed as written. **Retest after the ERROR-1010 fix (2026-11-08, second run, same phones, APK `77b1e108…`):** the initiator card now rendered over Nearby with matching codes (`464 780` on the Infinix-initiated success; `573 299` on the incomplete 12:46 Samsung-initiated attempt), one-sided accept still paired nothing, and the 12:49 Samsung-initiated retry paired after both accepts and wrote `paired_`+`pin_` on both sides; decline changed no trust. However two Samsung-initiated attempts failed with `security check failed` (12:24:38.562, 12:25:38.859) and one attempt (12:48) showed no initiator card for its whole window (ERROR-1013 / ERROR-1010 retest note). The Windows leg was attempted against the isolated desktop: both cards showed `949 262`, but the phone Accept landed after the card expired and the desktop auto-closed at its handoff deadline; Windows remains owed. **Release-closeout update (2026-11-08):** the residual failures were root-caused to the revoked-tombstone identity-mismatch (ERROR-1013) and fixed in `TofuPinVerifier`, plus the code-less-card mapper bug (ERROR-1010). On the fixed debug build, 8/8 pairing cycles passed (both directions × both accept orders × 2) and the post-revoke manual re-pair succeeded. Windows interop is scheduled separately in the closeout evidence folder. **Windows pairing done 2026-11-08:** isolated desktop `Flash Jaguar` (`9c4030b9…`) ↔ Infinix `Flash Hippo`, matching code `915 696`, both accepts; desktop log `Paired with Flash Hippo.` / `trusted=[adb2d87d…]` at 14:20:36, phone prefs `paired_9c4030b9…` + `pin_9c4030b9…`. The Windows file/chat interop is recorded separately in `interop-result.md` (chat PASS one way; file interrupted by the desktop's auto-close). Evidence: `retest-20261108T121940Z\phone-report.md`, `release-final-20261108T131525Z\android-code.md`, `interop-result.md`.
- **SECAUD-23 (Keepalive survives a clock change, SEC-D26-01):** Pair two phones and keep a chat idle. Set one phone's clock forward by an hour (Settings → Date & time, manual), then backward by an hour. **Pass:** the session stays up through both changes; no `WS: peer silent` / `Reaping` line appears and no redial is needed. Then let a session idle past its liveness window with the clock correct: it still reaps within the window (the fix did not disable the watchdog). Status: TODO
- **SECAUD-24 (Dependency verification blocks a swapped jar, SEC-D21-02):** On a scratch checkout, edit one recorded checksum in `gradle/verification-metadata.xml` (e.g. change the last hex digit of `org.jetbrains.skiko:skiko`). **Pass:** the build fails with "Incorrect checksum" naming that artifact and the file path. Restore it. Then delete the whole `gradle/verification-metadata.xml` locally: the build still passes but downloads without checks (that is what the file buys). Also confirm a normal full build (`allTests testDebugUnitTest assembleDebug`) is green with the file present, on a clean Gradle cache if one is available. Status: TODO
- **SECAUD-25 (A replayed hub message is refused, SEC-D15-02):** On a test hub, have device A (paired or colleague of B) send B a message while B is offline; use the admin console or a SQL client to push the mailbox row's `sent_at` back 30 days (`UPDATE mailbox_envelopes SET sent_at = sent_at - 2592000000`), then bring B online. **Pass:** B shows the message as refused, nothing new appears in the chat, and Settings → hub connection details count it under "Old messages refused". Then repeat without the change: the message is stored normally. On a hub with a 1-day `mailboxTtlDays`, a delivery two days old is refused and one an hour old is kept. Set a phone's clock 3 days behind, send through the hub to a phone with the correct clock: the message arrives (the sender stamps with the hub's time). Status: TODO


## OPT26-01..10 (2026-10-23) — Performance & Optimization Audit Verification Tests

All **Status: TODO**. Source: `docs/audit/optimization-2026-10-23/REPORT.md` and `findings-ledger.md`.

- **OPT26-01 (Launch splash gate delay removal, OPT-O01-01):** Cold launch on real device (Infinix X6882B or Samsung) with `FlashLaunchSplashGate` delay set to 0. Measure time from process start to chat list display via `adb shell am start-activity -W com.transfer.flash/.MainActivity`. **Pass:** Time-to-first-display drops by ~3.7s; chat list is interactive in <1.5s. Status: TODO
- **OPT26-02 (Unread count index & preview speed, OPT-O06-01):** Seed client SQLite database with 50,000 messages across 20 chats. Launch app and open chat list. **Pass:** Chat list unread badges and previews load in <20ms without scroll stutter or dropped frames. Status: TODO
- **OPT26-03 (Android APK ABI split verification, OPT-O22-01):** Build release APK with ABI splits (`tools\flash-gradle.cmd :app:assembleRelease`). Verify output artifacts in `app/build/outputs/apk/release/`. **Pass:** `app-arm64-v8a-release.apk` is <= 18 MB (down from 54.6 MB); installs cleanly on Android 14 test device. Status: TODO
- **OPT26-04 (Desktop DropTarget navigation jank, OPT-O19-01):** On Windows 11 desktop, navigate rapidly between 5 active chat conversations and type 50 characters. Capture frame rendering with profiler. **Pass:** Zero Win32 OLE `RevokeDragDrop` teardowns; frame render time stays <= 16.6 ms (60 FPS). Status: TODO
- **OPT26-05 (Hub file download fsync reduction, OPT-O23-01):** Download a 100 MB file from Hub over LAN on mobile and desktop. Monitor flash I/O syscalls via `strace` / ETW. **Pass:** Single `fsync` call at completion; download completes in <4 seconds on 5 GHz Wi-Fi. Status: TODO
- **OPT26-06 (Background wake lock release, OPT-O13-01):** Start a 100 MB transfer, turn phone screen off. After transfer completes, monitor wake locks via `adb shell dumpsys power`. **Pass:** `FlashTransfer` wake lock is released immediately on completion; AP enters deep sleep / power collapse within 15 seconds. Status: TODO
- **OPT26-07 (Optimistic local echo on chat send, OPT-O24-01):** In a 1:1 chat on phone, type a message and tap send. Observe composer and bubble. **Pass:** Bubble appears instantly (0 ms) with a pending clock/spinner icon; no input field freeze or disappearing text. Status: TODO
- **OPT26-08 (Single-pass streaming attachment hash, OPT-O05-01):** Send a 1 GB video file as attachment. Monitor disk read throughput via `adb shell cat /proc/[pid]/io` before transfer start. **Pass:** File is read from flash memory exactly once; no multi-gigabyte `hashOnly` pre-pass before offer creation. Status: TODO
- **OPT26-09 (Radio link idle sleep, OPT-O26-01):** Connect to a KISS Bluetooth radio modem. Keep chat idle. Monitor CPU and wake-ups via `dumpsys cpuinfo`. **Pass:** Zero 250ms periodic wake-ups; thread blocks indefinitely on socket read until incoming packet arrives. Status: TODO
- **OPT26-10 (Server test parallelization, OPT-O21-04):** Run `tools\flash-gradle.cmd :server:test` on workstation. **Pass:** All 656 tests pass across 4 parallel forks in <= 80 seconds with zero port collisions or deadlocks. Status: TODO


## PAIRLIB-01 (2026-10-23) — Pairing through the published library

- **PAIRLIB-01 (`engine.pairing`, ADR-224):** Build a small app (or the Flash Watch app) on `Flash.create()` from the `2.1.0-beta.3` library with no local patches, and a phone or desktop running Flash. Discover the peer, call `engine.pairing.beginPair(...)` from the main thread. **Pass:** both devices show the same 6-digit code; after `acceptLocal()` on both, each lists the other in `trustedPeers`; no `NetworkOnMainThreadException` and no "dropped FLASH_PAIR" in the log; `revoke` removes it. Also repeat with two peers asked before either answers (per-peer pending intent). Status: TODO


## RADVOICE-01..08 (2026-10-23) - Radio voice (hear and talk through the handheld)

Source: ADR-225, `docs/network/RADIO-AUDIO.md`. Needs the owner's phone, the VR-N76 / UV-Pro and a second radio (or scanner) on the same frequency.

**Owner report 2026-10-28: "radio voice works, talking works."** RADVOICE-01/02/03 are therefore taken as PASS on the owner's hardware (audio channel opens, speech is heard, holding to talk transmits and unkeys); the exact device/Android version and the chosen capture rate were not recorded, so RADVOICE-06 and RADVOICE-08 stay TODO. Everything else is **Status: TODO**.

- **RADVOICE-01 (audio channel opens):** Pair the radio (as radio and, if the phone lists it twice, as audio device). Radio gateway on, a remembered radio, open the Radio screen, switch "Listen to the radio" on. **Pass:** the card goes Connecting then Listening within 10 s; logcat `RadioVoice` / probe `radio.link.attempt` shows which strategy (insecure-sdp or secure-sdp) worked. **Fail:** "Could not open the radio's audio channel": record the attempt lines (decides whether a fixed-channel probe is needed).
- **RADVOICE-02 (receive):** With listening on, key a second radio on the same frequency and speak for 5 s. **Pass:** speech is audible and intelligible on the phone, the card shows Receiving with a moving level bar, and returns to Listening within 1 s of release; logcat shows `rx run start` / `rx run end`.
- **RADVOICE-03 (transmit):** Listening on, hold "Hold to talk" and say a test phrase for 5 s, release. **Pass:** the second radio receives it intelligibly, the handheld shows TX only while held and unkeys within 1 s of release (END frame).
- **RADVOICE-04 (coexistence with KISS):** Repeat 02 and 03 while the KISS gateway is Connected, then connect the KISS link while voice is listening. **Pass:** both stay up and a test message (diagnostics card) still sends; or the exact failure is recorded. **2026-10-28 (owner):** voice worked with KISS connected on both stations, and a chat text travelled Android -> desktop meanwhile, so the two halves do coexist (the desktop's cryptographic ACK came back too). The reverse text direction was not proven in the captured window (ERROR-869); re-run RADCHAT-DEV01 after the fix.
- **RADVOICE-05 (anti-doubling):** While the radio is receiving, press hold-to-talk. **Pass:** nothing is transmitted and the card says "The radio is receiving. Wait until it is quiet."
- **RADVOICE-06 (microphone permission and rates):** Fresh install, deny the microphone, hold to talk. **Pass:** the card asks for the microphone, "Allow microphone" opens the prompt, and talking works after allowing. Record the capture rate chosen on each phone.
- **RADVOICE-07 (lifecycle):** Switch the radio off, walk out of range and back, leave the screen while listening, lock the screen. **Pass:** a lost radio shows "The radio closed the audio link." or "...was lost.", leaving the screen releases speaker and microphone (no mic indicator), nothing stays keyed.
- **RADVOICE-08 (quality):** Compare intelligibility at the default bitpool 18 with a build at 40 (`RadioAudioSession(bitpool = 40)`) on a real transmission. Record which one to ship.

- **RADVOICE-09 (choose a bonded radio):** Pair the radio in Android settings first. Open Radio gateway, switch it on, Scan. **Pass:** the VR-N76 row shows **Use this radio**; tapping it goes Connecting then Connected, a remembered-radio card appears, and the voice card follows. Also try it after tapping Scan from the "Is this your radio?" card. Source: progress 2026-10-23 (radio connect). Status: TODO
- **RADVOICE-10 (desktop radio connect):** Windows Bluetooth paired with the radio (both VR-N76 entries may exist). Close every Flash instance, `desktop:run`, Radio gateway on. **Pass:** one "Is this your radio?" card for the entry that owns the COM port (34:FD on the owner's PC) or a list row with **Use this radio**; Confirm/Use goes Connecting then Connected and a remembered radio appears. Fail: record the status sentence and `~/.flash/desktop.log`. Status: TODO

- **RADVOICE-11 (desktop pairing and scan):** Windows, Flash closed then `desktop:run`, Radio gateway on. (a) Remove the VR-N76 entries in Windows Bluetooth settings, put the radio in pairing mode, open Scan in Flash. **Pass:** the radio appears within about 3 s of the scan start (not after 12 s) with a **Pair** button (not Use this radio). (b) Tap Pair. **Pass:** it pairs without a Windows wizard, a COM port appears, then it connects; if the radio refuses, the card says "Pairing was refused ..." with the pairing-mode step, never "wrong PIN". (c) Unpair in Windows only (radio still holding the bond), rescan. **Pass:** the row shows **Pair** again, not Use this radio. (d) With two VR-N76 entries paired, tap Use this radio on either. **Pass:** it opens the one with the COM port. Record in the log the Win32 result of the pair (`desktop.log` / probe) and whether Windows showed any prompt. Source: `docs/network/RADIO-WINDOWS-BLUETOOTH.md`, progress 2026-10-23. Status: TODO

- **RADVOICE-12 (desktop radio voice):** Windows, Flash closed then `desktop:run`, radio paired and connected, Radio gateway page. (a) The **Radio voice** card appears under the radio card. (b) Switch Listen on. **Pass:** within about 3 s it says listening (not an error); if it fails, the card names the reason. (c) Have another radio transmit. **Pass:** the PC speaker plays it and the level bar moves; no loud clicks. (d) Windows microphone allowed: hold the talk button for 2 s and say your callsign. **Pass:** the radio transmits (watch it or a second receiver), releasing unkeys it within 1 s; the card shows Transmitting only while held. (e) Hold talk while the radio is receiving. **Pass:** it refuses with the receiving message. (f) Turn the KISS link on at the same time and repeat (c). **Pass:** both work, or record which one drops (RADVOICE-04). (g) Leave the page. **Pass:** audio and microphone stop. Source: ADR-225 amendment, `docs/network/RADIO-AUDIO.md`. Status: TODO


## SHARE-MOB-01..08 (2026-10-24) — presenting the screen from Android (MediaProjection, ADR-102)

Source: ADR-102, `docs/calling/SCREEN-SHARE-DESIGN.md` section 8, `docs/ui/calling-ui.md` UI-050g, `docs/android-platform-notes.md`
(2026-10-24). Built and unit-tested, **nothing device-verified**. Needs two devices: an Android phone on this build as the presenter and
another device (phone or Windows) in the same video call as the watcher. Logcat filter `SHARE` / `CALL` / `SCREENCAP`. All **Status: TODO**.

- **SHARE-MOB-01 (a phone shares its screen in a 1:1 call):** video call phone A (this build) <-> phone B. On A: More -> Share screen -> "This device's screen" -> Share. **Pass:** the system consent dialog appears; after Allow, the Android "Sharing your screen" notification is in the shade within 1 s, B shows A's screen letterboxed with "A is presenting" within about 3 s, and A's own indicator strip says "You are sharing ...". Fail: record whether the dialog, the notification, the service (`dumpsys activity services FlashScreenCaptureService`) or the first frame was missing, and the logcat line from `FlashScreenCaptureProvider`/`SCREENCAP`.
- **SHARE-MOB-02 (the system's app picker):** API 34+ device: start a share and choose **a single app** instead of the whole screen. **Pass:** only that app is visible to B (no status bar, no other apps); note whether the picture is letterboxed inside black bars (expected: the capturer has no resize handling, see the platform note) and how much of the tile it wastes.
- **SHARE-MOB-03 (the status-bar chip revokes the share):** Android 15 QPR1+ device: share, then tap the system's status-bar chip (or lock the screen). **Pass:** the share stops by itself within about 2 s, A shows "The shared screen or window went away, so sharing stopped", the notification disappears, A's camera comes back if it was on, and B returns to the camera or avatar. **Also:** after the revocation, starting a new share works (fresh consent).
- **SHARE-MOB-04 (the notification's Stop action):** share, pull the shade, tap Stop on the "Sharing your screen" notification. **Pass:** the share ends, B returns to normal, the notification goes away, the call keeps running; repeating a share afterwards works.
- **SHARE-MOB-05 (consent refused and consent abandoned):** share, then press Back/Deny in the consent dialog. Then start a share and leave the dialog open for 10 s before denying. **Pass:** both times the picker closes, the call is untouched, A gets "Sharing could not start" once, and no notification and no service are left behind (`dumpsys`). No `SecurityException` in the log.
- **SHARE-MOB-06 (hang up / leave while sharing, 10 times):** share, then hang up from A; then share and hang up from B; then share and force-stop A. **Pass:** no crash on either side, the service is gone (`dumpsys`), the notification is gone, no camera or projection left on (no green/red privacy dot), and a new call can share again. Watch for `IllegalStateException` from `createVirtualDisplay` (a reused consent) in the log.
- **SHARE-MOB-07 (quality, frame rate and heat):** share a scrolling document or video for 5 minutes while B watches. **Pass:** the picture is readable (record whether 10 pt text is legible without zoom), the log's `CALL_RENDER` stats on B show about 10 fps and the share's own rung; record A's battery temperature before and after, and whether the phone warned about heat. Also rotate A during the share and confirm the picture follows (the capture size is fixed at start; record the exact behaviour).
- **SHARE-MOB-08 (take-over and the group case):** three devices in a group video call. A (Android) shares; B (desktop) then shares and confirms. **Pass:** A stops with "B started sharing, so yours stopped", the notification and service go away on A, everyone shows B. Then C (Android) shares in the same group call and is seen by both. Also check the group stage shows the presenter's tile with the "Presenting" chip.

## SHARE-ZOOM-01..06 (2026-10-24) — pinch to zoom into a shared screen (UI-050h)

Source: UI-050h in `docs/ui/calling-ui.md`, `ui/callui/.../FlashVideoZoom.kt` (unit-tested, `FlashVideoZoomMathTest`). Needs a presenter
(desktop or Android) and a watcher. All **Status: TODO**.

- **SHARE-ZOOM-01 (pinch in and drag on a phone):** watch a desktop screen share on a phone (1:1). Pinch out to about 3x, then drag with one finger in every direction. **Pass:** the picture grows around the pinch, follows the finger without lag or jitter, stops at the edge of the picture instead of showing black, and never shrinks below the whole picture. The camera picture of a normal call cannot be zoomed at all.
- **SHARE-ZOOM-02 (the way back):** while zoomed, tap the "Fit to screen" chip; then zoom again and pinch back in below 1x. **Pass:** both return to the whole picture with no offset left over; the chip appears only while magnified and sits over the picture without covering the presenter's name or the PiP.
- **SHARE-ZOOM-03 (the state resets by itself):** zoom in, then (a) the presenter stops and starts sharing again, (b) a different person starts presenting in a group, (c) the call ends and a new call starts. **Pass:** each time the picture is whole again at 1x, never left magnified from the previous share.
- **SHARE-ZOOM-04 (group stage and compact tile):** in a group video call with a presenter, zoom the stage tile; switch to the compact (one-video) layout and back. **Pass:** the same magnification applies to the presenter's tile in both layouts, a camera tile cannot be zoomed, and tapping a tile still pins/unpins it (a plain tap must not be swallowed by the zoom gesture).
- **SHARE-ZOOM-05 (1:1 tap-to-swap still works while presenting):** in a 1:1 call with a presentation, tap the main picture (swap to the self preview) and tap again. **Pass:** the swap still happens on a plain tap; while swapped the preview cannot be zoomed; swapping back keeps the zoom that was set.
- **SHARE-ZOOM-06 (desktop watcher):** watch the same share on Windows and pinch with a touchpad, or drag with the mouse. **Pass:** record what the desktop does (the gesture layer is Compose `detectTransformGestures`, so a touchpad pinch is expected to work and a mouse drag to pan while zoomed); the picture stays sharp when zoomed (the conversion size follows the zoom, up to the frame's own size), and the "Fit to screen" chip works.


## HUBWEB-01..09 (2026-10-25, rewritten same day) - the Flash Hub tab redesign web mock (`design/hub-web/`)

Source: `docs/ui/hub-web-redesign-2026-10-25.md`, `design/hub-web/README.md`. The **replacement** of the rejected Atlas
prototype, recording its HUBWEB-01..06 wording (the Atlas checks are marked OBSOLETE by the supersede banner in
`docs/ui/hub-web-atlas-prototype.md`). A standalone React + Tailwind design mock, **not product code and not in the
Gradle build**. Screenshot-verified in headless Chromium (12 page/state/viewport combinations, clean console) but has
not been looked at by a person in a real browser. All **Status: TODO**.
Run it with `cd design/hub-web; npm install; npm run dev` and open `http://localhost:5180`.
Both hosts are on screen at once: Android (bottom nav, left) and desktop (68dp sidebar, right).

- **HUBWEB-01 (it looks like Flash in the real shell):** compare each host against the running app. **Pass:** the Android frame's bottom nav is the hanging capsule with the sliding chip and the right tab sets (Hub badge; Transfers back when "Not enrolled"), the desktop rail is the 68dp medallion + icon wells + edge bar; colours are Pulse teal (not amber), type matches, cards/chips/tabs read as HubShapes; nothing else on the page pretends to be the app.
- **HUBWEB-02 (the hub reads as simple):** scroll the three segments News/People/Groups on both hosts. **Pass:** no hero card, no stat tiles, no count-ups, no rings; the org row is one calm line; each segment is a short scannable list; next to the 2026-10-20 implementation the reviewer should *want* less, not miss decoration.
- **HUBWEB-03 (departments become chips):** in People tap All / My department / each department chip. **Pass:** the list filters each time, "My department" marked, no separate Departments screen exists anywhere, and the set is still comprehensible as a place for every department.
- **HUBWEB-04 (the states survive):** walk App state = Offline · cached / Never synced / Removed / Not enrolled and hit Retry on Never synced. **Pass:** Offline shows the neutral data-age strip with grey dot and readable lists; Never synced shows caution strip + empty state + Retry that plays a skeleton into Fresh; Removed turns the whole tab into the removal notice on both hosts; Not enrolled removes the Hub item and puts Transfers back on BOTH navs.
- **HUBWEB-05 (honesty sentences, exactly):** open an unpaired colleague, a paired colleague online, and any announcement. **Pass:** the reach sentence differs per case (Wi-Fi now / through the company server / offline), the unpaired honesty note appears only when the peer is unpaired, and the plaintext-at-the-hub notice appears in the News list footer and the reader. Flag any sentence the owner would not sign (they must be `FlashHubCopy.kt` text).
- **HUBWEB-06 (presence rule D2):** in People find the colleague with withheld availability. **Pass:** that row shows **no dot and no slot at all** — not a grey dot, not an empty gap.
- **HUBWEB-07 (details per host):** on the desktop frame click a person and an announcement; on the phone frame do the same. **Pass:** desktop opens them only in the right detail pane (list + pane, never a sheet over the list); phone opens them only as a bottom sheet whose scrim covers the whole screen including the top bar and the nav; both include a clear close.
- **HUBWEB-08 (search):** open search, type "maya", Enter. **Pass:** grouped results (People/News/Groups), Enter opens the first person hit, Esc/back closes and clears the query, and the results keyboard/scroll do not trap focus.
- **HUBWEB-09 (light theme + narrow page):** switch Theme = Light and drag the window narrow until the frames stack. **Pass:** light keeps every hairline and chip legible, the phone bezel stays dark, no frame overflows its column, and the review-page controls stay reachable.

---

## RADCHAT-DEV07 - A lost ACK no longer strands a radio text (ERROR-870)

### Setup
Two paired Profile M stations with Wi-Fi off, both apps **rebuilt from the current tree**, both KISS TNCs enabled and linked
(`radio.link.up` on both). Logs open on both hosts (`desktop.log`, Android logcat). This test deliberately provokes the case
`RADCHAT-DEV06` step 5 only touches by accident: the receiver gets the text but its ACK never reaches the sender.

### Steps
1. Send one direct text from the desktop to the phone and let it reach **Delivered** (proves the baseline path).
2. Send a second text from the desktop. As soon as the phone shows it, **switch the phone's radio off** (or pull its power) before
   the ACK goes out. If the ACK escapes anyway, key the phone's PTT so the channel is busy at that moment, or repeat until the
   desktop still reads *"sent, waiting for acknowledgement"* after 30 s.
3. Turn the phone's radio back on and wait 30 s without touching the desktop.
4. Repeat once with a long message (over ~200 bytes, so it is segmented) and drop one segment: send it while the phone's radio is off,
   bring it back in the middle of the retries.
5. Health check: leave one text unacknowledged for 30 minutes (or lower the give-up temporarily) and confirm the bubble becomes
   Failed at give-up, not before, and that the peer still shows exactly one copy.

### Pass Line
```text
PASS: after the radio returns, the desktop log shows `radio.rx.retransmit` on the PHONE (acked=true) and `radio.tx.ack` follows it,
and the desktop's bubble turns Delivered within one retry interval (~25 s) instead of failing. The phone still shows ONE text.
For the segmented message, `radio.rx.partial` may be followed by `radio.rx.retransmit`/`radio.tx.ack` only once the whole message
has arrived; the completed message appears once, with no duplicate row. The 30-minute case still ends in Failed, honestly.
```
Interpretation if it fails: `radio.rx.retransmit acked=false` means the retry arrived for a message the phone never completed (expected
for a missing segment, wrong for the finished text); no `radio.rx.retransmit` at all on the phone means the retry frame never reached
it (look at `radio.rx.drop reason=` for `replay`/`duplicate_incomplete`, and at the TNC link) � that is ERROR-870 not fixed or an old
binary, not a new defect; a second copy of the text means the duplicate was stored instead of only acknowledged.

### Source
ERROR-870, `docs/network/RADIO-WIRE-FORMAT.md` section 10, `RadioChatEngineTest.radchatU13`/`radchatU14`.

### Status
TODO


## PERF-A01..A07 (2026-10-30) - Stream A (build) after the integrator review

Stream A's own two items were in `logs/streams/build/backlog-additions.md`; they are folded in here with the corrections the
review forced (ADR-231, `logs/streams/build/INTEGRATOR-REVIEW.md`).

### PERF-A01 - Per-ABI APK sideload (was Stream A's own A01)
- **Area:** Android release packaging
- **Source:** `OPT-O22-01` (REVERTED by the integrator, then built 2026-10-31 - see ADR-243)
- **Setup:** Not needed. The splits are on since 2026-10-31 and `tools/build-release.ps1` collects every output the build reports.
  They are signed by the script, which also refuses a stale or missing output.
- **Steps:** run `tools\build-release.ps1 -Target android`, then install `dist\<ver>\Flash-<ver>-arm64-v8a.apk` on an
  arm64 phone, launch, place a call, open an encrypted chat. (The unsigned per-ABI file works too.)
- **Pass condition:** no `UnsatisfiedLinkError`, WebRTC initialises, the SQLCipher database opens.
- **Status:** TODO, runnable since 2026-10-31 (ADR-243 answered PERF-A04; approved by ADR-232 item 9 on 2026-10-30).

### PERF-A02 - Regenerate the baseline profile on a device
- **Area:** startup / ART profiles
- **Source:** `OPT-O01-03`, `OPT-O28-01`
- **Setup:** a phone on USB with debugging; the `:benchmark` module needs a `benchmark` build type on `:app` first (it does
  not have one, so `:benchmark` compiles but cannot run). The hand-written `app/src/main/baseline-prof.txt` was deleted
  because it was not generated and at least one rule cannot match.
- **Steps:** add the `benchmark` build type + signing to `:app`, run `BaselineProfileGenerator` on the phone, replace
  `app/src/main/baseline-prof.txt` with the generated file, then `StartupBenchmark` before/after.
- **Pass condition:** a generated profile (not hand-written) is in the APK and startup is measured, not asserted.
- **Status:** TODO.

### PERF-A03 - Desktop installer smoke test
- **Area:** Windows packaging (`O22-02` stripped sqlite jar, `O22-05` Material 2 excluded, `O19-04` JVM flags, jlink modules)
- **Source:** ADR-231, EXP-80 addendum
- **Setup:** `tools\flash-gradle.cmd :desktop:packageMsi`, install the MSI on a Windows machine.
- **Steps:** launch; open a chat that has history (opens the SQLCipher database through the stripped driver); open Settings;
  place a 1:1 call; open the Hub tab; quit and relaunch.
- **Pass condition:** no `NoClassDefFoundError` / `UnsatisfiedLinkError` / missing-module error at any step, and the window
  renders without missing Compose classes.
- **Status:** TODO — scheduled by ADR-232 item 10: **before the next Windows build ships.** This is the only way
  `O22-02`/`O22-05`/`O19-04` stop being claims.

### PERF-A04 - Owner decision: ship per-ABI APKs?
- **Area:** release distribution
- **Source:** `OPT-O22-01`, ADR-231
- **Setup:** measured sizes in EXP-80: arm64 17.55 MB, armv7 11.65 MB, x86_64 19.03 MB, universal 54.63 MB.
- **Steps:** decide whether the release ships one universal APK (today's behaviour) or per-ABI files, then if per-ABI update
  `tools/build-release.ps1`, `docs/release-build.md` and the `REL-*` checks together.
- **Pass condition:** a documented release flow that produces the chosen artifact(s), and `build-release.ps1` runs green.
- **Status:** DECIDED 2026-10-30 (ADR-232 item 9) — **ship per-ABI *and* universal**: `Flash-<version>.apk` stays universal,
  and `Flash-<version>-arm64-v8a.apk` (17.55 MB) is added. Implementation pending, and it must do all three of: collect
  `app/build/outputs/apk/release/*.apk` instead of the single hard-coded name, **fail on a stale output** (the script only
  `Test-Path`s today, so a leftover APK from an earlier build would be signed and shipped), and update
  `docs/release-build.md` + the `REL-*` checks. Then PERF-A01 becomes runnable.

### PERF-A05 - `:server:test` at four forks
- **Area:** server test suite under the new fork setting
- **Source:** `OPT-O21-04`
- **Setup:** `tools\flash-gradle.cmd :server:test --rerun-tasks`
- **Pass condition:** 661 tests, 0 failures; no port/socket collisions.
- **Status:** PASS - 2026-10-30, `dev` after review (`68128d00`), 661/661 green (7 test JVMs of other modules were running at
  the same time). Wall clock not re-measured; the stream's 7 m 10 s -> 5 m 22 s claim is therefore still unverified.

### PERF-A06 - Desktop tests with the stripped sqlite driver
- **Area:** `O22-02` (`StripSqliteTask`)
- **Source:** `OPT-O22-02`
- **Setup:** `tools\flash-gradle.cmd :desktop:jvmTest --rerun-tasks`
- **Pass condition:** the suite that opens the SQLCipher database (`ChatDbKeyStoreTest`, `DesktopEngineBootTest`,
  `FlashDesktopEngineTest`) passes with only `classes/` + the host native library in the jar.
- **Status:** PASS - 2026-10-30, 243 tests, 0 failures (the old ERROR-106 desktop failure did not reappear).

### PERF-A07 - `RealFlashChatRepositoryTest` must stop sleeping
- **Area:** `:core:messaging` host tests (Stream D's file)
- **Source:** ERROR-873
- **Setup:** `tools\flash-gradle.cmd :core:messaging:testAndroidHostTest --rerun-tasks` while another heavy test task runs
  (`:server:test` is enough).
- **Steps:** replace `delay(20)`/`delay(100)` in `pins are stored per conversation, newest first...` and
  `delete for everyone sends direct action only for the local author` with an explicit wait on the state, then run the suite
  at `maxParallelForks = 2` ten times.
- **Pass condition:** 688/688 green on every run, with no sleep-based assertion left in those two cases.
- **Status:** PARTLY DONE - 2026-10-31: `ef66a56a` replaced both fixed delays with explicit waits (the pin case waits for
  the millisecond to advance, the delete case polls the two conditions it asserts). Still TODO: ten runs at
  `maxParallelForks = 2`. Per-task forks stay at 1 until then.

## PERF-D01..D04 (2026-10-31) - Stream D (data) after the integrator review

The stream's `backlog-additions.md` was an empty header; these are written by the integrator from
`logs/streams/data/INTEGRATOR-REVIEW.md`.

### PERF-D01 - Chat list and history paging on a long thread
- **Area:** `:core:messaging` history paging (`O04-01`)
- **Source:** `O04-01`, `logs/streams/data/INTEGRATOR-REVIEW.md` §4
- **Setup:** a phone with a conversation of at least 2 000 messages (import or generate), animation on.
- **Steps:** open the chat; scroll to the oldest loaded row so `loadMoreHistory` runs; repeat five times; then type in the
  composer and send one message while older rows are still loading.
- **Pass condition:** the list never jumps while older rows append, the oldest row count grows, and a send while loading
  still lands at the bottom. Logcat shows no `slow statement >= 100ms` line during plain scrolling.
- **Status:** TODO.

### PERF-D02 - Search deep link into a long thread
- **Area:** search → `targetMessageId` window resolution (`countNewerThan`)
- **Setup:** the same 5 000-message thread; a search hit for a message 4 000 rows back.
- **Steps:** tap the hit; repeat from a forwarded card and from a notification for the same chat.
- **Pass condition:** the target is on screen and pulsing within the first frame set, and the history above it is loadable.
  A stale target id (delete the message after searching) shows the newest page instead of an empty screen.
- **Status:** TODO.

### PERF-D03 - The summary projections have no consumer
- **Area:** `:core:persistence` `OrgMemberSummary` / `SwarmContentSummary` (`O06-08`)
- **Source:** `logs/streams/data/INTEGRATOR-REVIEW.md` §2.6
- **Steps:** decide per type: give the projections a caller that does not need `statementBytes` / `manifest`, or delete them.
- **Pass condition:** no public DAO method without a production caller (or a documented "prepared for <feature>").
- **Status:** TODO.

### PERF-D04 - In-memory SQLite for the client tests
- **Area:** test infrastructure (`O27-04`, never attempted by the stream)
- **Steps:** open the migration/DAO suites against an in-memory database where a file is not the point of the test; keep file
  databases for the migration chain.
- **Pass condition:** the persistence suites are faster and still green, with the migration harnesses still on files.
- **Status:** TODO.

## PERF-T04..T09 (2026-10-31) - Stream T (transfer) after the integrator review

Stream T's own `PERF-T01`..`T03` are in `logs/streams/transfer/backlog-additions.md`; these are the review's additions
(`logs/streams/transfer/INTEGRATOR-REVIEW.md`).

### PERF-T04 - A real single pass for the whole-file hash
- **Area:** wire (`O05-01`/`O07-01`, gated in plan §8)
- **Steps:** design a frame that carries the file digest after the last chunk (or buffer the digest), then drop the
  `chunker.hashOnly` pre-pass from `MultiStreamDispatcher.send()`.
- **Pass condition:** an outgoing 2 GB file is read from disk once, measured, with whole-file verification still failing a
  corrupted receive.
- **Status:** TODO — needs an owner/wire decision first.

### PERF-T05 - A production `SeekableChunkSource` (`O23-02`)
- **Area:** `core/engine` host source opener
- **Steps:** implement `openAt` over the filesystem path (okio `FileHandle.source(offset)`), keep the byte-stream fallback
  for `content://`, and assert the payload of a resumed send (the old test only checked counters).
- **Pass condition:** resuming a paused 2 GB send reads only the missing range (measure with a disk counter), file hash
  matches.
- **Status:** TODO.

### PERF-T06 - `.part` staging (`O07-02`)
- **Area:** host destination naming
- **Steps:** give the receive path a `<name>.part` staging name (or drop the rename in `ReceivePipeline`), and prove a
  cancelled receive leaves no half file in the user folder.
- **Pass condition:** a cancelled or failed receive leaves no partial file under the destination name; the finished file is
  renamed once.
- **Status:** TODO.

### PERF-T07 - Wire the FAT32 4 GiB check (`O23-03`)
- **Area:** Android storage probe
- **Steps:** inject `isFat32Volume` from a volume/mount check on the chosen destination and send a >4 GiB file to a FAT32
  volume.
- **Pass condition:** the transfer is refused before it starts with the size reason; the same file succeeds on exFAT.
- **Status:** TODO.

### PERF-T08 - Buffered `saveToGallery` (`O23-06`)
- **Area:** gallery export
- **Steps:** stream the copy through a buffered source/sink in chunks instead of byte by byte.
- **Pass condition:** a 2 GB export completes with a plausible duration and a matching hash.
- **Status:** TODO.

### PERF-T09 - Is 3 s of ACK drain grace enough?
- **Area:** `MultiStreamDispatcher` endgame (`ACK_DRAIN_GRACE_MS`, was 15 s; the settle is `ENDGAME_SETTLE_MS` = 2 s)
- **Setup:** two devices, a hopeless-ish Wi-Fi link (one bar, 200 ms RTT).
- **Steps:** send a 500 MB file; repeat on a good link with the receipt side throttled.
- **Pass condition:** no session ends while chunks are still in flight; the endgame recovers a dropped chunk instead of
  failing the transfer, and a healthy link reaches the endgame with nothing missing (no duplicates at all).
- **Source:** ADR-253, ERROR-894.
- **Status:** TODO.

### PERF-T10 - A resumed send must not put its whole tail on the wire twice
- **Area:** `MultiStreamDispatcher` endgame settle (ERROR-894)
- **Setup:** two devices; a file big enough to fill the 8-frame feed buffers (>= 64 MB at the default chunk size).
- **Steps:** send it, pause mid-file from the Transfers screen for ~10 s, resume, finish.
- **Pass condition:** the wire totals stay within one duplicate round. Read the sender's `chunksSent` in the completion line
  (`TRANSFER: transferId=... chunks=...`) against `totalChunks`: `chunksSent <= 2 x pending` (a single round is expected - the
  receiver only ACKs every 32 chunks). Three rounds or more means the endgame re-sent before its queued output reached the wire.
- **Source:** ERROR-894, ADR-253.
- **Status:** TODO.

## PERF-U01..U06 (2026-10-31) - Stream U (UI) after the integrator review

The stream's own `PERF-U01` is below, rewritten to cover the whole delivered set (it named only the fling); `U02`..`U06`
are the review's additions and come from `logs/streams/ui/INTEGRATOR-REVIEW.md` §4 and §5.

### PERF-U01 - The delivered UI optimisations do not cost fluidity
- **Area:** `:ui:chat` draw-phase reads, `contentType` reuse, quoted-reply single pass, bottom-nav single-pass `Layout`,
  splash per-frame constructions (ADR-262..265, `EXP-095`..`EXP-098`)
- **Source:** the stream's `PERF-U01`, broadened by `logs/streams/ui/INTEGRATOR-REVIEW.md` §5.
- **Setup:** Infinix X6882B or BelFone SCP810, animation on, a conversation with 500+ messages spanning attachments,
  quoted replies, day separators and voice notes.
- **Steps:** (a) fling the list at full speed from tail to head and back, especially across calendar-day boundaries;
  (b) send a message and watch the bubble appear, then confirm it is replaced by the durable row with no flicker or
  duplicate; (c) play a 30 s voice note and scroll during playback; (d) scroll a chat with 30 images, both already-decoded
  and never-seen-this-session, and watch the height of each image placeholder; (e) cold-start the app and watch the splash.
- **Pass condition:** no frame > 16.6 ms at the 90th percentile (Android Studio GPU profiler or Macrobenchmark
  `frameDurationCpuMs`) during (a); the echo bubble appears where the durable row will be and never coexists with it (b);
  the waveform bars and the duration label advance without the card stuttering (c). (d) may still shift on a **first**
  pass over an image - that is `EXP-098`'s honest limit, not a failure; a shift on a **second** pass is a failure.
- **Note:** the `EXP-095`/`EXP-096` "0 B per frame"/"90-100 % recomposition reduction" figures are withdrawn as unmeasured;
  this test is what replaces them.
- **Status:** TODO.

### PERF-U02 - The desktop can still archive a chat without swiping (behaviour change)
- **Area:** `FlashChatListRow` / `isSwipeToDismissSupported` (ADR-… `OPT-O04-05`)
- **Source:** `logs/streams/ui/INTEGRATOR-REVIEW.md` §4.1.
- **Setup:** Windows desktop build, a chat list with at least three chats.
- **Steps:** try to swipe a row with the mouse or trackpad (expected: nothing happens - desktop no longer allocates a
  `SwipeToDismissBox` per row); then long-press a row → selection mode → Archive in the selection action bar; repeat for
  Unarchive.
- **Pass condition:** the swipe is gone by design and the selection-mode Archive/Unarchive path works from the desktop
  without a mouse-capture problem. If the selection path is unreachable or broken, this change must be reverted - it
  removed a gesture and this is the path that makes the removal acceptable.
- **Status:** TODO.

### PERF-U03 - Opening the keyboard at (nearly) the bottom of a chat scrolls to the newest message
- **Area:** the IME-visibility auto-scroll (`OPT-O24-04`, new `FlashImeVisibility` seam)
- **Source:** `logs/streams/ui/INTEGRATOR-REVIEW.md` §4.2.
- **Setup:** Android phone, a chat with several screens of history.
- **Steps:** (a) scroll to the very bottom, tap the composer, let the keyboard open; (b) scroll up ~3 screens, tap the
  composer; (c) scroll to *almost* the bottom (one short flick away), tap the composer; (d) do (a) with reduce-motion on;
  (e) open the keyboard on the desktop build (expected: no scroll - desktop has no IME inset).
- **Pass condition:** (a) animates to the newest message; (b) does not move; (c) is the ambiguous case - record which way
  it goes and whether it looks wrong, because the `atBottom` guard is read before the inset is applied; (d) still scrolls
  (or deliberately does not, consistently); (e) never scrolls.
- **Status:** TODO.

### PERF-U04 - An echo whose durable row never arrives (open risk, decide the fix)
- **Area:** the optimistic echo overlay (`FlashOptimisticEchoMath`), ADR-261
- **Source:** `logs/streams/ui/INTEGRATOR-REVIEW.md` §5.
- **Setup:** a paired phone; a way to make `onSendText` drop the message without writing a row (e.g. hub/radio path
  down, or a send made while the outbox is full).
- **Steps:** send a message under that condition; wait; look for a `Pending` bubble with no durable row behind it;
  leave and re-enter the chat.
- **Pass condition:** either the echo is retired (a signal now exists) or the behaviour is written down as accepted.
  The overlay has no way to learn a send failed, so today the bubble can sit there for the session. **This is not a
  bug to fix with a timeout** - a timeout would remove a bubble whose row is merely slow, which is the normal case on a
  loaded device. The fix is a completion/failure signal on `onSendText` (an interface change, owner's call).
- **Status:** TODO.

### PERF-U05 - A silently-dropped settings write leaves the switch lying
- **Area:** the optimistic settings switch (`OPT-O24-05`)
- **Source:** `logs/streams/ui/INTEGRATOR-REVIEW.md` §5.
- **Setup:** Android phone, Settings screen, TalkBack on.
- **Steps:** flip a setting whose write can fail (e.g. a setting persisted through the engine while the service is not
  running); make the write fail; watch the switch and listen to the announcement.
- **Pass condition:** a **failed** write snaps the switch back to the stored value (the local state is keyed on `checked`,
  so a parent value change resets it). A write that is dropped with no value change at all leaves the switch visually on
  while the setting is off, and `stateDescription` announces the optimistic state to the screen reader at the same time.
  Record which of the two happened; the second is the risk.
- **Status:** TODO.

### PERF-U06 - Wiring `compose_compiler_config.conf` (not wired anywhere)
- **Area:** `:ui:chat` build file; `ui/chat/compose_compiler_config.conf`
- **Source:** ADR-260, `logs/streams/ui/INTEGRATOR-REVIEW.md` §5.
- **Steps:** add the file to `:ui:chat`'s `composeCompiler { stabilityConfigurationFiles.add(...) }` **alone**, in its own
  commit, so a stale-UI regression can be attributed to it.
- **Pass condition:** after wiring, a message that changes only in a way the config declares stable (a new `List` with
  equal contents) still recomposes the list; i.e. no stale UI. Then run `PERF-U01`'s fling again and compare.
- **Note:** declaring `kotlin.collections.*` stable is an unverified promise to the compiler and its failure mode is a
  stale UI, not a crash. Do not wire it as a drive-by change inside another task.
- **Status:** TODO.

## PERF-N01..N03 (2026-10-31) - Stream N (network/discovery) after the integrator review

From `logs/streams/net/INTEGRATOR-REVIEW.md`. `N`'s own `PERF-N01` (handshake latency) is kept as `N01` and rewritten,
because the number the stream attached to it came from a test that times nothing.

### PERF-N01 - Reconnect handshake latency on two real phones
- **Area:** TLS session resumption and the per-peer `SSLContext` cache (ADR-271)
- **Source:** `EXP-100`; `logs/streams/net/INTEGRATOR-REVIEW.md` §4.
- **Setup:** two phones on one Wi-Fi network, both already paired.
- **Steps:** connect them; force a disconnect (turn Wi-Fi off for ~5 s and back on, or move out of range and return);
  capture both devices' logcat with the `CONNECTION` and `TLS` tags across the reconnect; repeat five times; then repeat
  the whole thing after a **cold app start** on both, where no session can be cached.
- **Pass condition:** each post-disconnect reconnect is visibly faster than a cold-start handshake, and the peer's pinned
  identity is still enforced (no unpinned peer is admitted). **Do not** treat ~3 ms as the target - the stream's
  "~28-35 ms → ~2.5-4.0 ms, ~88 %" came from a loopback test that times nothing, so there is no baseline to hit yet.
  Record the actual numbers; that is what the next `EXP` entry needs.
- **Status:** TODO.

### PERF-N02 - A chat message stays instant while a transfer saturates the uplink
- **Area:** the priority lane in `BoundedSendQueue` (ADR-270, `OPT-O09-01`/`O14-01`)
- **Source:** `EXP-101`; `logs/streams/net/INTEGRATOR-REVIEW.md` §4.
- **Setup:** two phones, one sending a 500 MB file to the other.
- **Steps:** during the transfer, send text messages at a steady rate from the sender; also let a keepalive interval pass
  (watch for a spurious disconnect); repeat with the receiving phone's screen off.
- **Pass condition:** messages appear at the receiver while the transfer is running, and the connection is not dropped
  during the transfer. The stream's "< 1 ms" is withdrawn - the property to look for is *ordering and liveness*, not a
  number. A `WS send queue full for 5000ms` line in logcat is the failure this test is looking for: it means the wait
  expired and the frame was rejected, so the message was lost rather than delayed.
- **Status:** TODO.

### PERF-N03 - Discovery liveness on a flat/broadcast-only network, and a network switch
- **Area:** `MulticastTransport` health/broadcast fallback (the rejected `OPT-O10-07`), `LanRouteChooser`'s 5 s snapshot
  TTL (`OPT-O10-03`), `NsdTransport` restart debounce (`OPT-O10-06`), the multicast-lock lease (`OPT-O10-02`)
- **Source:** `logs/streams/net/INTEGRATOR-REVIEW.md` §2 and §3.4/§3.5; `EXP-102`.
- **Setup:** (a) an access point or router with **client isolation or multicast blocked**, so peers can only find each
  other over broadcast; (b) a phone with Wi-Fi and mobile data both up, and a second AP of the same SSID if available.
- **Steps:** (a) start both phones on that network and watch `DISCOVERY` for at least five minutes without touching
  either; (b) with both devices connected, switch the phone from one AP/SSID to another (or Wi-Fi off → back on) and
  time how long until the peer is Found again; (c) repeat (a) with the phone's screen off for two minutes.
- **Pass condition:** (a) the peer does not alternate Found/Lost - the rejected `O10-07` would have produced a flap every
  ~60-80 s on exactly this network, which is why it was reverted; (b) a new network produces a discovery restart (the
  duplicate-restart skip must not swallow the *first* notification of a network that is genuinely new); (c) the multicast
  lock is held while it is needed and released when browsing stops, and no `MulticastLock` leak appears.
- **Note:** `LanRouteChooser`'s snapshot cache has a 5 s TTL and no invalidation hook, so a route change can be up to 5 s
  stale. Record whether (b) ever shows a dial going out of the old interface.
- **Status:** TODO.

---

## PERF-G01..G08 (2026-11-01) - Stream G (Android) after the integrator review

From `logs/streams/android/INTEGRATOR-REVIEW.md`. The stream's own `PERF-G01`..`G08` are kept, with `G01` and `G02`
rewritten to cover the two repairs: the CPU wake lock now follows a live **session**, and the keepalive skip now honours the
ADR-232 opt-in. Every pass condition is an observable state or a same-device comparison against the reverted build; the
numbers the stream first wrote ("< 50 ms", "> 90 % deep sleep") were never measured and are gone. Nothing here has run on a
device.

### PERF-G01 - The CPU wake lock follows the session, not the process
- **Area:** battery / wake locks / AP suspend (`OPT-O13-01`, ADR-280 and its 2026-11-01 amendment)
- **Source:** `EXP-105`; `logs/streams/android/INTEGRATOR-REVIEW.md` §3.1.
- **Setup:** a physical Android device and a paired peer (Infinix X6882B, a Samsung handset, or the BelFone).
- **Steps:** (a) with no session - peer's Flash off - background Flash, screen off, 60 minutes; read `adb shell dumpsys power`
  and `dumpsys batterystats --charged com.transfer.flash`. (b) connect the peer, background Flash, screen off, 30 minutes;
  the peer must still show this device online and a message from it must arrive. (c) repeat (a) on a build with
  `updateCpuWakeLockState()` stubbed back to the unconditional acquire, same device, same day.
- **Pass condition:** (a) `flash:ws-mesh` absent or held for a minority of the window, with
  `Released CPU wake lock (mesh idle - AP suspend allowed)` in logcat; (b) the lock is held for the whole window
  (`Acquired CPU wake lock (... peers=true ...)`), the link never drops and the message arrives. Record held-time and
  deep-sleep time for both builds in (a): a drop in held-time with a rise in deep sleep is the result, and the figures are
  the record, not a gate.
- **Status:** TODO.

### PERF-G02 - The keepalive worker skips only when the user has not asked to stay reachable
- **Area:** battery / WorkManager / SQLite / background reachability (`OPT-O13-02`, ADR-281 and its amendment, ADR-232)
- **Source:** `EXP-106`; `logs/streams/android/INTEGRATOR-REVIEW.md` §3.2.
- **Setup:** a physical Android device.
- **Steps:** (a) Settings -> "Keep listening in the background" **OFF**, empty outbox and transfer queue; force a run with
  `adb shell cmd jobscheduler run -f com.transfer.flash <jobId>` (or wait for the 15-minute period); watch logcat and
  `dumpsys power`. (b) Repeat with the setting **ON** and the queues still empty. (c) Repeat (b) after
  `adb shell am kill com.transfer.flash`, so the run starts in a cold process where the in-memory mirror is empty.
- **Pass condition:** (a) the skip line appears (`queues empty and keep-listening is off; skipping headless engine boot`),
  no WebSocket bind and no NSD registration for that run, no `flash:*` wake lock taken. (b) and (c) no skip line: the engine
  boots and the session window runs even though nothing is queued - (c) proves the opt-in is read from its on-disk copy.
  Record the elapsed time; the stream's "< 100 ms" was a target, not evidence.
- **Status:** TODO.

### PERF-G03 - Android 15 FGS timeout during verification pauses instead of killing
- **Area:** storage / transfer resilience / Android 15 `dataSync` timeout (`OPT-O13-03`, ADR-282)
- **Source:** `docs/android-platform-notes.md` (Android 15 hard timeout); `logs/streams/android/errors.md`.
- **Setup:** an Android 15 (API 35) device or emulator.
- **Steps:** start a multi-GB send or receive, wait until chunk transfer ends and the row enters `Verifying`, then
  `adb shell cmd activity timeout-service com.transfer.flash`; check the row, reopen the app and resume.
- **Pass condition:** the row is stored `Paused` with reason `SERVICE_TIMEOUT` (not `Failed`), and verification completes
  after resuming with the hash intact.
- **Status:** TODO.

### PERF-G04 - Transsion Tier 3 silent audio is gated on the screen being off
- **Area:** battery / Transsion Hiber freezer / audio (`OPT-O13-04`, ADR-285)
- **Source:** `EXP-107`; `docs/android-platform-notes.md`.
- **Setup:** a Transsion handset (Infinix X6882B or Tecno Camon 20) with the audio tier forced.
- **Steps:** connect a peer so the tier starts; screen ON -> expect the pause line; screen OFF -> expect the resume line;
  leave the screen off for 30 minutes with `adb logcat | grep -i hiber` running.
- **Pass condition:** `PLAYSTATE_PAUSED` while interactive and `PLAYSTATE_PLAYING` only while non-interactive, and no Hiber
  freeze of the Flash UID while the screen is off with a session active. The current it saves is unmeasured.
- **Status:** TODO.

### PERF-G05 - Flash does not fight a music player for audio focus
- **Area:** audio / UX / Transsion keep-alive (`OPT-O13-07`, ADR-285)
- **Source:** `logs/streams/android/INTEGRATOR-REVIEW.md` §5 (the cooldown spends the shield while it waits).
- **Setup:** a Transsion handset with Spotify or YouTube Music installed.
- **Steps:** start music, then connect/disconnect a peer a few times so the tier is re-evaluated; watch
  `adb logcat | grep -i TranssionHiber`.
- **Pass condition:** `AUDIOFOCUS_LOSS` is followed by the 10-minute cooldown log and **no** further focus request until the
  cooldown ends or the app is foregrounded; music is never interrupted.
- **Status:** TODO.

### PERF-G06 - Discovery drops to ECO on screen-off, except while work is live
- **Area:** network / discovery / screen lifecycle (`OPT-O13-05`, `OPT-O10-01`, ADR-283)
- **Source:** `logs/streams/android/INTEGRATOR-REVIEW.md` §2 (closes the Wave 2 handoff: `setScreenActive` now has callers).
- **Setup:** any physical Android device with a peer nearby; preferred mode `STANDARD`.
- **Steps:** screen OFF -> expect `downscaling discovery to ECO` and `setScreenActive(false)` reaching `CompositeDiscovery`;
  screen ON -> expect the preferred-mode restore; then start a transfer and turn the screen off mid-transfer.
- **Pass condition:** the two calls arrive on the right edges, the in-transfer case does **not** downscale (it downscales
  when the transfer finishes), and the peer stays discoverable in all three. There is no percentage target.
- **Status:** TODO.

### PERF-G07 - The automatic subnet sweep waits for cold start to settle
- **Area:** startup / discovery / sockets (`OPT-O01-04`, ADR-286)
- **Source:** `EXP-108`; `INITIAL_SWEEP_START_DELAY_MS = 30_000L`.
- **Setup:** any physical Android device on a LAN where mDNS finds a peer.
- **Steps:** force-stop, clear logcat, cold start; note the first probe relative to process start; then press "Scan network"
  immediately after launch.
- **Pass condition:** no automatic subnet probe within the first 30 s, an explicit scan still probes immediately, and the
  peer is still found by NSD in the usual couple of seconds. The launch-time saving is `PERF-G07`'s to state, and it is
  currently unknown.
- **Status:** TODO.

### PERF-G08 - The idle foreground service stops, and the opt-in keeps it up
- **Area:** service / Play policy / settings (`OPT-O13-06`, ADR-232, ADR-284)
- **Source:** `logs/streams/android/INTEGRATOR-REVIEW.md` §3.3 (the stop was unreachable and one-shot as delivered).
- **Setup:** any physical Android device, best on one that shows the FGS notification.
- **Steps:** (a) no peers, nothing queued, hub offline: open Flash, press Home, keep the screen on. (b) Repeat, connecting a
  peer inside the 30 s window. (c) Repeat (a) with "Keep listening in the background" ON.
- **Pass condition:** (a) `Idle grace expired ... Stopping connectedDevice foreground service` about 30 s later and no
  foreground notification left (`dumpsys activity services com.transfer.flash`); reopening Flash starts it again.
  (b) `Idle grace expired but work reappeared; keeping ...` and the service survives. (c) the service stays up. Also check
  the row reads "Keep listening in the background" with the subtitle "Stay reachable with nobody connected; the system may
  still stop it", and that searching "background transfers" still finds it.
- **Status:** TODO.

---

## PERF-H01..H07 (2026-11-01) - Stream H (hub) after the integrator review

From `logs/streams/hub/INTEGRATOR-REVIEW.md`. No benchmark harness was added anywhere on that branch, so every figure its
report carried is withdrawn and each test below names the number that has to replace it. `PERF-H04` now says explicitly
that the client still acks one message at a time, and `PERF-H07` covers the repaired `putChunk`.

### PERF-H01 - A 20 000-member directory sync on a low-memory Android phone
- **Area:** enterprise directory sync / memory footprint (`OPT-O16-02`, `OPT-O25-02`, `OPT-O02-03`; ADR-295/297)
- **Source:** `EXP-112`; `logs/streams/hub/INTEGRATOR-REVIEW.md` §4.
- **Setup:** an entry-level device (2 GB RAM) enrolled on a hub whose directory holds 20 000 members.
- **Steps:** fresh install, enrol, let the sync run to completion through the UI while watching `adb logcat` for
  `OutOfMemoryError`, GC storms and ANR, with `adb shell dumpsys meminfo com.transfer.flash` during and after; then search a
  member by name.
- **Pass condition:** the sync completes without `OutOfMemoryError` or an ANR, the profile shows the full member count and
  search finds a member. Record peak heap, duration and longest GC pause - the stream's "below 32 MB / 100 ms" were written
  before any device ran it.
- **Status:** TODO.

### PERF-H02 - A 500 MB hub file over WAN, cleanly and after a pause
- **Area:** sealed file transfer / WAN throughput and the three-chunk pipeline (`OPT-O16-01`, `OPT-O23-01`; ADR-291/292)
- **Source:** `EXP-111`; the "2.5x-3.5x" and "14.9 -> 41.0 MB/s" are withdrawn.
- **Setup:** a hub on the internet, an Android client on 4G/5G (50-80 ms RTT), a 500 MB file.
- **Steps:** upload through the hub and download to a second device; record elapsed time, throughput and the `hubfile.*`
  probes; repeat with a pause and resume mid-file.
- **Pass condition:** the file arrives with a matching hash after the clean download and after the pause/resume; the
  pipeline never deadlocks, never stalls longer than one RTT window and never drops the relay. Throughput is recorded, not
  gated. Also watch the descriptor count (`adb shell ls /proc/<pid>/fd | wc -l`) across several paused downloads, because
  ADR-292 keeps one handle per paused transfer.
- **Status:** TODO.

### PERF-H03 - Relay scale soak with the production JVM profile
- **Area:** server scalability / memory (`OPT-O02-07`, `OPT-O17-01`, `OPT-O17-04`; ADR-299)
- **Source:** `docs/deploy/HUB-SERVER-DEPLOYMENT.md`; the per-connection figures there are estimates.
- **Setup:** a Linux host running the production profile (`-Xmx2g`, `-XX:+UseG1GC`, `-XX:+ExitOnOutOfMemoryError`).
- **Steps:** ramp to 1 000 sessions, hold an hour with a steady message rate; repeat at 5 000; record resident heap, GC
  pauses, socket drops and tail relay latency.
- **Pass condition:** no `OutOfMemoryError`, no restart, no mass socket drop, every session's messages delivered. Record
  heap per connection so ADR-299's estimate can be replaced by a measurement.
- **Status:** TODO.

### PERF-H04 - Mailbox drain after a long offline period
- **Area:** mailbox relay (`OPT-O16-04`, ADR-296)
- **Source:** `logs/streams/hub/INTEGRATOR-REVIEW.md` §3.2 - the batched ack exists but **no product path sends a batch**.
- **Setup:** two devices and a hub; one offline long enough for its mailbox to fill.
- **Steps:** queue ~1 000 messages for the offline device, reconnect over flaky cellular, watch
  `adb logcat | grep -iE "mailbox|recv_ack"` and the hub's audit lines.
- **Pass condition:** every message arrives exactly once, a reconnect immediately afterwards redelivers nothing, and the
  drain completes. Record the time and the frame count: today the client sends one ack per message, so a batching saving
  here would mean `HubChatBridge` grew a batched drain.
- **Status:** TODO.

### PERF-H05 - Chunk writer lock hold time (harness first)
- **Area:** server / SQLite write concurrency (`OPT-O17-02`, ADR-290)
- **Source:** `EXP-110`; the "14.8 ms -> 0.18 ms" is withdrawn. The harness does not exist yet.
- **Steps:** write a timed harness in `:server:test`: 1 000 sequential 1 MiB `putChunk` calls, then a two-thread contention
  case (a small mailbox write against a continuous upload) recording the mailbox write's latency distribution.
- **Pass condition:** the mailbox write is not blocked for the duration of a chunk's disk write on the staged build. Report
  the hold time for both builds; no percentage is assumed.
- **Status:** TODO.

### PERF-H06 - Group fan-out serialises once
- **Area:** relay fan-out / CPU (`OPT-O17-03`, ADR-294)
- **Source:** `EXP-113`; the "8.2 ms -> 0.4 ms" is withdrawn.
- **Setup:** `:server:test` with 500 fake sessions and Flight Recorder.
- **Steps:** time `RelayFrameRouter.handleGroupSend` and sample allocations with `jdk.ObjectAllocationSample`, once with the
  shared encoded frame and once with per-recipient encoding.
- **Pass condition:** one encode per fan-out is observed (a single serialisation in the allocation sample) and every
  recipient still receives the frame. Report both timings.
- **Status:** TODO.

### PERF-H07 - A killed hub never leaves a chunk row without its file
- **Area:** server / durability (`OPT-O17-02` as repaired, `OPT-O23-01`; ADR-290/292)
- **Source:** `logs/streams/hub/INTEGRATOR-REVIEW.md` §3.1; the stream's own version did not cover the staged write.
- **Setup:** a hub whose process can be killed, plus a client uploading a multi-chunk file.
- **Steps:** `kill -9` the hub mid-upload at several different chunk boundaries; restart and resume; then complete the file
  and download it back.
- **Pass condition:** after every kill the hub starts, and for every index the file either has its `file_chunk` row and a
  readable chunk file or neither - never a row whose chunk file is missing (`GET /api/v1/files/{id}` plus a download
  attempt per received index). No `chunk-*.part` file survives a resumed upload, and the completed download matches the
  source byte for byte.
- **Status:** TODO.

### PERF-H08 - What the hub presence poll actually costs (the number behind `OPT-O16-03`'s revisit condition)
- **Area:** client / hub presence (`EnterpriseHub.pollHubPresence`, `hubOnlineDeviceIds`; ADR-298)
- **Source:** `docs/network/PRESENCE-CONNECTIONS-PLAN.md` "2026-11-01 - Recommendation: presence, push and hub sync";
  the withdrawn figures of `OPT-O16-03`.
- **Setup:** an enrolled client against a hub seeded with 0, 1, 500 and 2 000 visible members, with the hub's request log
  and a client-side byte counter, on 4G as well as Wi-Fi.
- **Steps:** idle for ten minutes in three states - nothing else running; a chat open; the app closed to the tray - and
  record requests, response bytes and radio state changes for each.
- **Pass condition:** the numbers are recorded and they confirm or refute the recommendation's arithmetic (a full poll is
  up to 4 requests of 500 rows, every 15 s: order 1-2 MB/min). No wall-clock assertion (ERROR-938).
- **Status:** TODO.

## 5.W4. Wave 4 paired profiling (reviewed 2026-11-01; do after functional checks)

Every numeric headline in EXP-115..124 is WITHDRAWN/NOT MEASURED. Host correctness is not timing/frame/CPU/heap/
compression evidence. Use base `baf77753` and repaired tree on the same hardware/provider/settings, reproducible
workloads and isolated data. Record exact commit, command/harness, warmup, distributions and retained bytes.
Do not clear the owner's install or copy signing keys/configuration. Physical sessions require named authorization.
Full delivered/superseded procedures remain in `logs/streams/{desktop,kernel}/backlog-additions.md`.

### PERF-E01 — Paired desktop startup, crypto and icon profiling
- **Setup:** supported Windows desktop, identical isolated saved state/settings/JDK on base and repaired tree;
  profiler records process start, first Compose frame and readiness separately; cold/warm repeats.
- **Steps:** inspect EC generation, vault/DPAPI, pairing and icon rasterization on EDT/Compose/IO. Use isolated fresh
  and paired state, inspect common icons at available DPI; record distributions rather than fastest launch.
- **Pass:** unconditional composition does not initialize/wait on pre-ready pairing; assembly warms before readiness.
  Common icon requests do not eagerly rasterize large sizes; pairing/discovery work when ready. Report actual latency/
  allocations, not immediate-first-frame or integrated high-DPI guarantee. Linux needs its own result; no macOS claim.
- **Source:** ADR-304/309, ERROR-945, EXP-115; DesktopEngineBootTest, DesktopTaskbarBadgeManagerTest.
- **Status:** TODO.

### PERF-E02 — Resize, navigation, collection and prompt behavior/profile
- **Setup:** real Compose/AWT desktop window, recomposition tooling, peer offering files; OS/UI scale/pixel-to-dp
  conversion recorded; same base/repaired workload.
- **Steps:** resize within/across 600/840dp, switch Chats/Transfers/Settings/Hub, update radio/hub telemetry, send offer/
  retryable failure during progress churn; inspect taskbar icons at available DPI. Functional checks before profiling.
- **Pass:** geometry follows width; class changes only at thresholds. Navigation does not reinstall window-owned
  DropTarget. Settings-only collection local without breaking owners. Relevant prompt/actions update, not byte/speed
  churn. Record class-consumer versus full-geometry recompositions; no zero-root or timed-debounce claim.
- **Source:** ADR-300..303/309, EXP-116; DesktopNotificationManagerTest, DesktopTransferToastModelTest.
- **Status:** TODO.

### PERF-E04 — Real-process logger admission, overflow, shutdown and profile
- **Setup:** isolated developer desktop process with production sink and controlled slow Writer/console fixture;
  preserve owner's desktop.log; paired base/repaired latency workload.
- **Steps:** identifiable records/throwables from eight producers; normal throughput, overflow and blocked output.
  Graceful exit after tail record; separately timeout close then release writer. Capture admission latency, accepted/
  dropped counts/order and write/flush/close owner. Functional assertions before profiling.
- **Pass:** producers never write output; sole worker owns write/flush/close. Non-overflow graceful exit drains accepted
  queue order; overflow drops newest/counts it. Timeout neither closes under worker nor adds writer. Actual buffer
  16,384 characters; prior FileWriter internally buffered. Failures/forced kill best-effort, no all-lines guarantee.
- **Source:** ADR-306, ERROR-946, EXP-118; DesktopFileLogSinkTest (three latch tests pass).
- **Status:** TODO.

### PERF-E05 — Dispatcher concurrency versus whole-process thread/RSS inventory
- **Setup:** same desktop/JDK/workloads base/repaired; JMX/thread dumps/RSS, stack settings, IO property and native/
  network pools recorded. Repeat user-supplied IO property.
- **Steps:** inventory idle and transfer/call/radio threads; separately instrument active operations on limited engine
  IO view. Compare measured concurrency/thread/memory changes, not estimates.
- **Pass:** IO default 16 only if unset; limited view admits <=8 concurrent operations in that view. User property
  preserved; workloads complete. Total JVM threads separate; no under-20 cap or fixed per-thread memory promise.
  Investigate actual growth/leaks, not the mere existence of other pools.
- **Source:** ADR-307, EXP-119.
- **Status:** TODO.

### PERF-K01 — Logging/probe caller behavior, allocations and frame impact
- **Setup:** physical supported Android and desktop developer harness, actual LAN mesh; representative eager/lambda
  logs and vararg/flat probes, same sink/rate/workload base/repaired. Authorized session/isolated data.
- **Steps:** disabled DEBUG lambda incrementing counter, enabled DEBUG and eager Strings; flat 0..8 fields versus
  vararg including null/control/Unicode/long values. Capture allocations/gfxinfo/frame timing/latency; distinguish
  current product callers from synthetic migrated callers.
- **Pass:** disabled body counter zero; enabled/eager and flat/vararg bytes/order/bounds/levels preserved. Flat avoids
  Pair/vararg-array, not builders/Strings/boxing. Report actual caller mix/latency/jank/allocation; no predetermined
  FPS gain, <1 FPS loss or unimplemented 100MB/s Wi-Fi Direct requirement.
- **Source:** ADR-310, ERROR-955, EXP-123; FlashLogTest, FlashProbeTest, docs/testing/PROBES.md.
- **Status:** TODO.

### PERF-K02 — Public-key cache and realistic crypto/directory profiling
- **Setup:** same Android/desktop hardware, provider/JDK/API recorded; isolated 5,000-member directory plus cache
  hit/miss/eviction >1,024-key fixtures, paired base/repaired runs.
- **Steps:** parse/verify/whole-sync separately, cold/warm/churn; copied/mutated invalid SPKI, bad signatures and
  concurrency. Profile AES seal/open separately, HMAC key changes, SHA and KeyFileVault RNG/FD using test-only material.
- **Pass:** membership never bypasses verification/trust; invalid mutated bytes rejected; sync/output bytes match base.
  Report distributions/CPU/thermal/allocations/FD without 50%/doubled-throughput/<20s guarantee. Separate security
  hashing from transfer hashing and unchanged Android PassphraseKeeper RNG. Combined seal+open is not individual timing.
- **Source:** ADR-312, ERROR-953/954/938, EXP-121/122; parity/concurrency tests.
- **Status:** TODO.

### PERF-K03 — Physical Android logger/flush/rotation and explicit developer gzip export
- **Setup:** supported physical Android and developer harness explicitly calling exportGzip (no app caller); isolated
  log dir and writable/slow/failing outputs, standard gzip decoder. Defaults five ~1,000,000-byte files plus at most one
  encoded-line overshoot each; no strict total-byte/2.5MB claim.
- **Steps:** sanitized logs/header, rotation, enqueue during export, block dequeued throwable before flush; reject
  destination replacing source. Decode/compare stable header/chronological snapshot; inspect temp files/latency/size/
  drops; exercise crash/stop/full storage without secrets. Functional assertions before compression profiling.
- **Pass:** flush accounts for in-flight dequeued records; export sources cannot rotate during copy/be overwritten.
  Standard decoder checks gzip CRC/bytes, not an independent CRC mechanism. No uncompressed export tempfile in harness;
  slow export may overflow/drop newest/count it, explicit calls may block. Report failures/content/size/time without
  durable-delivery/flash-wear guarantees. Product Android Share logs remains text/plain .txt.
- **Source:** ADR-311, ERROR-956, EXP-124; RotatingFileLogSinkTest, AGENTS.md §24.
- **Status:** TODO.

### PERF-K04 — Paired NFKD folding semantics and bounded-cache profiling
- **Setup:** same Android/desktop hardware, ASCII/accented/decomposed/compatibility/Turkish-I/Greek/Cyrillic/CJK/emoji/
  long strings; locale, warmup, hit/miss mix, concurrency and >512 unique entries recorded.
- **Steps:** compare every result to NFKD + mark removal + lowercase base; profile cold misses/warm hits/ASCII/concurrent
  eviction separately; measure retained bytes, not just entries.
- **Pass:** same semantics including locale changes, safe concurrent churn. Publish reproducible timings/allocations;
  no cross-date audit comparison/>95% promise. 512 entries is not total-String-byte bound.
- **Source:** ADR-313, EXP-120; SearchFoldingTest, SearchFoldingConcurrencyTest.
- **Status:** TODO (Unicode/locale/concurrency host checks pass; physical/performance not run).

### PERF-R01..R05 — radio stream (stream R, merged 2026-11-02, ADR-330/331, EXP-130..133)

Not one of these has been run: no radio or phone was in the session. They are the only way to turn the stream's host-level
numbers into device facts.

- **PERF-R01 — idle-hour wake-ups and battery.** *Setup:* one Android phone paired to a handheld radio, app open, no traffic
  for one hour; `adb shell dumpsys batterystats` before and after, plus `dumpsys alarm`. *Steps:* connect, leave idle, then
  send/receive one text after the hour. *Pass:* the text still arrives, no reconnect storm, and the wake-up count is in the
  order of the heartbeat (tens per hour) rather than thousands. *Source:* ADR-330, EXP-130. *Status:* TODO.
- **PERF-R02 — delivery latency on air.** *Setup:* two stations on one channel. *Steps:* send texts of 1, 200 and 1000
  characters, five times each, measuring send→ACK. *Pass:* latency scales with segment count (EXP-133 predicts ~3.3 s per
  segment) and the acknowledgements arrive. *Source:* EXP-133. *Status:* TODO.
- **PERF-R03 — UI and I/O stay free during a failed probe.** *Setup:* phone, radio switched off, open the radio screen.
  *Steps:* start a connect attempt and use the app (scroll a chat, open settings). *Pass:* no ANR, no frozen frames, the
  attempt fails with the documented sentence. *Source:* `OPT-O26-05`. *Status:* TODO.
- **PERF-R04 — 300 texts on a lossy channel.** *Setup:* two stations, marginal link (loss injected by distance or a
  simulator). *Steps:* send 300 texts while receiving; watch `radio.tx.ack`, `radio.rx.retransmit`, memory. *Pass:* all 300
  arrive, the ACK table stays ≤ 256, no OOM, no permanent stall of the receive path. *Source:* ADR-331. *Status:* TODO.
- **PERF-R05 — the suite and the golden frame after merge, on hardware paths.** *Setup:* desktop with a real USB serial
  radio and an Android phone over RFCOMM. *Steps:* re-run `:core:radio:jvmTest` and the radio golden-frame check, then send
  one text over each transport. *Pass:* 273/0 and byte-identical golden frames; both texts delivered. Also the first
  runtime exercise of the jSerialComm write path (ERROR-971). *Source:* ERROR-971, merge record. *Status:* TODO.
- **RADCHAT-DEV03..07 re-run** (no routing changed, but the transport paths did): same steps as recorded in the radio
  sections above; *Pass:* unchanged behaviour plus the PERF-R01 numbers. *Status:* TODO.

### PERF-S01..S02 — swarm stream (stream S, merged 2026-11-02, ADR-320..324, EXP-125..128)

Every swarm number so far is desktop-JVM only. These are the device checks that turn them into facts; none has been run.

- **PERF-S01 — three devices, one 2 GB file.** *Setup:* three phones in one group (one of them a Windows desktop if
  available), a single 2 GB file, the group swarm on. *Steps:* send the file, let all members finish, then repeat with one
  device thermally loaded (or `THERMAL` throttled) and once with one member paused and resumed. Watch `swarm.piece.timeout`,
  `swarm.sched.stall`, `swarm.recv.wasted`, `swarm.send.dropped`. *Pass:* (a) every member finishes and the whole-file hash
  matches on all of them; (b) **fairness** — each member is served within the first minutes rather than two members holding
  the slots (ADR-322/`OPT-O08-03`); (c) the thermally loaded device steps its serve profile down instead of hashing at full
  rate (ADR-323); (d) idle wake-ups are in the hundreds per hour, not thousands (ADR-320/`OPT-O08-05`, EXP-125 is JVM only);
  (e) a resumed transfer continues from its persisted pieces; (f) a group that cancelled **65+** files still exchanges
  Summaries (ERROR-963's reachable failure was exactly this); (g) the wasted-duplicate ratio stays low.
  *Source:* ADR-320..324, EXP-125..127, ERROR-961/963. *Status:* TODO.
- **PERF-S02 — Android piece I/O, only if `OPT-O23-07` is ever reopened.** *Setup:* a phone, `simpleperf` available.
  *Steps:* profile the piece read/write path (`RandomAccessFile` vs the heap-wrapped buffer) on the same file. *Pass:* a
  measured improvement on ART, not a desktop extrapolation — EXP-128 rejected the change on desktop because it was 2.1×
  slower there. *Source:* EXP-128. *Status:* TODO (not required unless the finding is reopened).

### PERF-C01..C03 — calls stream (stream C, merged 2026-11-02, ADR-341..343, EXP-135..139)

Nothing call-side is device-verified: no camera, microphone or second device was available, and several findings could not
even be written without one.

- **PERF-C01 — call quality on two devices.** *Setup:* two phones (one Android, one Windows desktop), a group call and a
  1:1 call. *Steps and pass conditions:* (1) mute the desktop camera → the **webcam LED goes off** and the sensor stops
  (this is the fork change; it is inert until `PERF-C03`); (2) flip camera while muted → the camera does not come back on
  (ERROR-981); (3) an occluded 1:1 tile stops converting frames (CPU drop, no black video when uncovered); (4) a 4-party
  call reports mesh stats at ≤10 Hz without stutter (was 50 Hz); (5) PTT is intelligible both ways and the learned start
  gate lowers to ~60 ms over three clean bursts and rises on a lossy one; (6) the desktop's first press is not clipped
  (audio lines pre-warmed); (7) `AudioTrack.getPerformanceMode()` reports `LOW_LATENCY` on API 26+; (8) desktop video is not
  black (the SDP/video path is untouched by `O11-05`); (9) the dock lays out correctly at 360 dp and on a tablet.
  *Source:* ADR-341..343, EXP-135..139, ERROR-981. *Status:* TODO.
- **PERF-C02 — `CALL_DIAG` quality fields on a degrading link.** *Setup:* two devices, one with a bandwidth/loss limiter.
  *Steps:* read `CALL_DIAG` during a clean stretch, then under loss and under jitter. *Pass:* `jb` rises with jitter, `plc`
  rises with loss, `|avDrift| < 50 ms` in steady state, and a field is **absent** rather than 0 when its counters are
  missing. *Source:* `OPT-O28-03`, probes proposal `call.quality`. *Status:* TODO.
- **PERF-C03 — republish the WebRTC fork.** *Setup:* release access. *Steps:* `:webrtc-kmp:webrtc-kmp:publishToMavenLocal`
  (or the JitPack release), bump the app's fork version, rebuild, then repeat `PERF-C01` steps 1–2. *Pass:* the desktop
  camera LED goes off on mute with the published artifact, not just the source tree. *Source:* ADR-103,
  `third_party/webrtc-kmp/MODIFICATIONS.md`, `OPT-O11-02`. *Status:* TODO — until this is done the camera fix ships
  **inert**.

## 5.W1. Wave 1 safety fixes (2026-11-03; device checks owed)

The Wave 1 fixes (`c75862b4`, `8780e40`, `5ab9c9f7`, `25b6b762`) and ADR-351 (`1ce825d2`) are on `dev`; unit tests are
green. These are the two-device checks that still gate confidence.

### W1-TLS-01 — Forget a peer without restarting the app
- **Setup:** two phones, paired, both apps open and connected; a live session. (Run 2026-11-04: Infinix X6882B / Android 14 + TECNO SPARK 40 / Android 15, both on the Infinix hotspot, same `fix/wave1-safety` debug APK.)
- **Steps:** (1) on A, Forget/Unpair B; (2) **without restarting A**, have B dial A or send a message; (3) repeat after restarting A.
- **Pass (corrected after the run):** A may accept an **unpaired** transport session so a new device can pair, but it must not accept sealed chat, file or call content, and the pin/pairing/session key must be gone. The sender must not be told the message was delivered. Before the fix, a resumed TLS 1.3 session could skip the trust manager for up to 24 h.
- **Result 2026-11-04:** **PARTIAL - security half passes, UX half fails.** Pairing with code 261 811 succeeded; `w1session` was delivered. Revoke on A (no restart) removed `paired_cfc5089d`, `pin_cfc5089d` and `session_key_cfc5089d` from A's prefs. B's Wi-Fi toggle forced a reconnect; A accepted an unpaired session and then dropped every `FLASH_SEC` frame with `no stored session key`; A's chat never received `afterrevoke`. B still showed "Connected" and `afterrevoke` as sent and re-sent every 2-16 s. See `ERROR-982` and `W1-REVOKE-02`.
- **Second/final run after ADR-351 (2026-11-04/05):** Infinix X6882B + Samsung SM-G986U1, paired with code 417 319, delivered `before-revoke`, revoked on the Infinix. The Samsung logged `Flash Hippo no longer trusts you. Pair again to reconnect.`; both stores dropped `paired_`/`session_key_`; the Infinix moved the peer to DISCOVERED with Pair. On 2026-11-05 the header fix was verified on both phones: after the revoke the Samsung header read **Not paired** while an unpaired session was up. The chat title still falls back to the raw device id (cosmetic). The Samsung auto-redial re-added a TOFU **pin** for the unpaired peer (it cannot deliver trusted content). The outbox budget is unchanged.
- **Source:** `c75862b4`, `docs/security.md` section 7, `ERROR-982`, ADR-351. **Status:** PARTIAL (security pass; notice pass; header unit-tested; outbox/tombstone owed)

### W1-REVOKE-02 - The revoked sender must learn, not retry silently
- **Setup:** as `W1-TLS-01`, after A revokes B.
- **Steps:** toggle B's Wi-Fi, send from B, watch both UIs and logs for two minutes.
- **Pass:** B stops showing "Connected" and either marks the message failed with a reason or removes the peer from trusted; the outbox stops retrying; A closes the session or refuses it with a typed reason; no `FLASH_SEC` retry loop remains.
- **Result 2026-11-05 (ADR-351):** PASS for the notice and header: the Samsung logged the sentence and its chat header flipped from **Connected** to **Not paired**; the Infinix moved the peer to DISCOVERED. **Partial:** the outbox still follows the wall-clock budget (the notice is not a receipt), an outbound first-use dial can re-add a TOFU pin for the now-unpaired peer, and the chat title falls back to the raw device id.
- **Negative ack (2026-11-05):** implemented: a receiver that drops a `FLASH_SEC` with no session key resends `PAIR_REVOKE` at most once per 10 s, and the revoked side fails its queued messages (`failPendingToPeer`). Unit-tested; the device run is `W1-NACK-01` below. Old peers without `pr1` keep the budget path.
- **Source:** `ERROR-982`, ADR-351. **Status:** PARTIAL (notice+header pass; negative ack unit-tested, device owed; old-peer budget/tombstone/title owed)

### W1-NACK-01 — A queued message fails as soon as the revoke is seen
- **Setup:** two paired phones running the negative-ack build; A paired with B.
- **Steps:** force-stop A (or turn its Wi-Fi off) so B has no live session; on B send `queued-nack` (it stays queued); start A; on A, Nearby -> Revoke B. Repeat once with the first revoke frame effectively lost (force-stop A's app between the revoke and B's reconnect) to exercise the no-session-key resend.
- **Pass:** B's queued message becomes **Failed** within seconds, not after the wall-clock budget; B's log carries `CHAT: Failed 1 queued message(s) to <id>: The other device no longer trusts you. Pair again to reconnect.`; B's header reads **Not paired**; A's log carries `Received FLASH_SEC from <id> with no stored session key; dropping`; the resend is limited to one per 10 s per peer.
- **Source:** ADR-351, `ERROR-982`, `FlashInboundRouter.onUnreadableSecuredFrame`, `RealFlashChatRepository.failPendingToPeer`. **Status:** PASS 2026-11-08 (retest after ERROR-1011; the original failure is retained below). **Original run:** two-phone run on the 2.2.0 debug build. A revoked B while B was offline; B queued `queued-nack` and reconnected. A logged nine `Received FLASH_SEC ... with no stored session key; dropping` lines over three minutes, but B received no `PAIR_REVOKE`: it stayed **Connected**, kept the message at **Sent**, and failed it only when B was locally revoked during cleanup (04:11:57) with "The other device no longer trusts you." The Android legacy inbound path (`DiscoveryEngineHolder.kt:2643-2645`) returns after the log and does not call the negative-ack callback that `FlashInboundRouter`/`Flash.kt` implement. The security half holds (A never stored the message). Evidence in the 2026-11-08 Results log entry and `key-log-excerpts.txt`. **Retest 2026-11-08 (second run, fixed APK `77b1e108…`):** A revoked B while B was offline; on reconnect B logged `Flash Hippo no longer trusts you. Pair again to reconnect.` at 12:37:04.087 and its queued `retest-nack` became **Failed** at 12:37:04.102 with `Failed 1 queued message(s) to adb2d87d…: The other device no longer trusts you. …`; A logged `Received FLASH_SEC frame from 9a644186… with no stored session key; dropping` at 12:37:03.514 and resent the revoke once, and B's header read **Not paired**. All pass conditions met; evidence in `retest-20261108T121940Z\phone-report.md`.

### W1-REVOKE-03 — A revoke stays forgotten: no automatic re-pin, manual Pair still works
- **Setup:** two paired phones on the same network; A paired with B.
- **Steps:** on A, Revoke B. Leave both phones running (or toggle B's Wi-Fi) so B's discovery/auto-connect sees A again. Inspect B's prefs for `revoked_<A>`/`pin_<A>`; then on B tap Pair on A, complete the code pairing, and send a message.
- **Pass:** after the revoke, B's prefs contain `revoked_<A>` and **no** `pin_<A>`; B's auto-connect does not dial/pin A (no `Auto-connect dialing peer=...A...` followed by a pin write); A still appears in B's Nearby with Pair. After a successful manual Pair, `revoked_<A>` is gone, the pin is saved, and the message is delivered. A manual Pair must not be blocked by the tombstone.
- **Source:** ADR-353, `FlashTrustStore.isRevoked`/`revokedAt`, `savePin` gate, auto-connector sightings filter. **Status:** PASS 2026-11-08 (retest after ERROR-1011; the original failure is retained below). **Original run:** after A revoked B, A's prefs held `revoked_9a644186…` with **no** `pin_9a644186`/`paired_9a644186` (local half passes), but B held `paired_adb2d87d…` and `pin_adb2d87d…` with **no** `revoked_adb2d87d…`, because B never learned of the revoke (no `PAIR_REVOKE` on the Android legacy path). B stayed Connected. Manual Pair after the revoke was not retried; the tombstone/no-auto-dial half could not be evaluated on B. Units still pass. **Retest 2026-11-08 (second run):** after the offline revoke, B reconnected, received the revoke notice and wrote `revoked_adb2d87d…` with **no** `pin_`/`paired_` for A; auto-connect did not re-pin; A stayed in B's Nearby with **Pair**. A manual Pair at 12:49 cleared `revoked_`, saved the pin and delivered texts both ways. Auto-dial/no-pin, tombstone and manual-Pair halves all pass; evidence in `retest-20261108T121940Z\phone-report.md`.

### W1-TITLE-01 — A revoke never turns a chat title into a raw device id
- **Setup:** two paired phones with a delivered message, so the chat has a known name.
- **Steps:** on A, Revoke B. On B, open the chat list and then the conversation with A; repeat after restarting B. Also open a conversation whose peer was never named.
- **Pass:** the list row and header keep the last known name (e.g. "Flash Olive") before and after the revoke/restart; the raw UUID is never shown. A never-named peer reads **Unknown device**, not its device id. The name is presentation only; the header still says **Not paired**.
- **Source:** ADR-353, `RealFlashChatRepository.directChatTitle`/`directTitleCache`, `RealFlashChatRepositoryTest` title tests. **Status:** PASS 2026-11-08 (retest after ERROR-1011; the original failure is retained below). **Original run:** the title half passes: after A revoked B, B's chat list and open header kept **Flash Hippo**, never the raw UUID. The header/notice half fails: B stayed **Connected** (not **Not paired**) until B was locally revoked during cleanup, because no `PAIR_REVOKE` reached it. Restart was not repeated. Evidence in the 2026-11-08 Results log. **Retest 2026-11-08 (second run):** B received the revoke on reconnect, its chat list and header kept **Flash Hippo** and the header read **Not paired**; a force-stop/relaunch at 12:37:45 preserved both, and the failed queued bubble plus the completed file were still there. The raw UUID was never shown; evidence in `retest-20261108T121940Z\phone-report.md`.

## 5.W2. Wave 2 performance measurements (2026-11-05; host baseline only)

`EXP-141` records the host loopback 200 MB result: 64 KiB was 72.2 MB/s vs 256 KiB 64.5 MB/s, with 253 MB vs 515 MB
thread allocation. That is a pipeline CPU/framing measurement with a `MemorySink`; it does not justify changing the
default chunk size. These are the measurements still owed by the review's Wave 2.

### W2-XFER-01 — 4 GiB transfer, 64 vs 256 KiB, 5 GHz and hotspot
- **Setup:** two phones on 5 GHz LAN, then the same pair on a hotspot; a 4 GiB file on the sender's storage.
- **Steps:** transfer with 64 KiB chunks (current default), record; repeat with the 256 KiB profile; repeat with two
  pauses. On both, record sender and receiver wall time, CPU time, peak RSS and (if available) disk read bytes.
- **Pass:** a completed transfer on each path with no OOM/thermal stop; the numbers are recorded with phone models,
  Android versions, band, channel width, router/hotspot, chunk size and file hash; the default is changed only if the
  256 KiB result is better by a margin that survives the run-to-run spread.
- **Source:** NectarLink review Wave 2, `EXP-141` host baseline, `EXP-001`/`EXP-075` older cells. **Status:** TODO.

### W2-AND-01 — Android 1 h screen-off baseline with one paired peer
- **Setup:** Infinix X6882B (Android 14), screen off, one paired peer visible, no transfer; Wi-Fi on.
- **Steps:** `dumpsys batterystats --reset`, wait 1 h, read the app's wakelock/alarm/network lines and `dumpsys meminfo`;
  repeat cold/warm `am start -W` and a 5x `dumpsys gfxinfo` scroll on the same build.
- **Pass:** a recorded 1 h battery percentage and wakelock count, cold/warm start, PSS and jank; compared with `EXP-140`
  and with the same measurements in airplane mode to separate radio cost. No claim of "background supported" from this.
- **Source:** NectarLink review Wave 2 / D1/D2/D6, `EXP-140`. **Status:** PARTIAL (`EXP-140` cold/warm/PSS/gfxinfo done;
  1 h battery TODO).

### W2-DESK-01 — Desktop JFR and tray memory
- **Setup:** Windows desktop release build, one peer online, no transfer; then a 1 GB transfer.
- **Steps:** start JFR before the transfer, record 60 s idle and the transfer; `Get-Process` working set with the window
  open and after tray-hide; idle CPU 60 s; record MSI/EXE installed size.
- **Pass:** JFR shows no unexplained full-GC/compilation storm; tray-hide working set and idle CPU are recorded; the
  numbers are compared with the pre-change baseline and any change is justified by them.
- **Source:** NectarLink review Wave 2 / E1/E2/E3/E7. **Status:** TODO.

### W1-FRAME-01 — Malformed HELLO
- **Setup:** a test harness (desktop CLI or a small client) that can send a raw `FLASH_WS_HELLO` to the phone.
- **Steps:** send a HELLO with a blank `deviceId`, then one whose `name` contains a raw CR/LF, then a well-formed HELLO.
- **Pass:** both malformed frames close the connection; no `unknown` peer appears in the session registry or UI; the log names "HELLO without a deviceId" or a framing rejection; the well-formed HELLO still connects.
- **Source:** `8780e40`. **Status:** TODO (needs the harness)

### W1-PAIR-01 — Five failed pairings lock the peer out
- **Setup:** two phones; a harness or test build that can force a wrong comparison code (a bad `PAIR_CONFIRM`).
- **Steps:** five failed attempts from B to A inside ten minutes, then a sixth request; wait five minutes and try again; complete a successful pairing and repeat four failures.
- **Pass:** A shows "Too many pairing attempts. Wait five minutes, then try again."; the sixth request shows no consent card; after the lockout a request works; a success clears the count so four later failures do not lock.
- **Source:** `5ab9c9f7`. **Status:** TODO (needs the harness; the limiter itself is unit-tested)

### W1-RESUME-01 — A source file changed between sessions
- **Status:** IMPLEMENTED (Room v22 -> v23, ADR-352); unit and migration tests green; **device run owed**.
- **Setup:** two paired phones; a file large enough for several chunks (8 MiB or more is enough).
- **Steps:** start a send; pause it or force-stop the sender mid-transfer; change the source file with the **same size** but different content; resume/Retry. Repeat with an unchanged file. Finally, send the changed file again from the composer (a new transfer id).
- **Pass (ADR-352):** the changed file becomes **Failed** with "The file changed while it was being sent. Try sending it again."; the sender's confirmed chunks are cleared, so a Retry does not skip them; no corrupt file is delivered. The unchanged file resumes and completes. A new send of the changed file starts from zero and completes.
- **Why not an in-place zero restart:** the receiver keys its session on `(transferId, fileId)`; an in-place restart is rejected as SESSION_CONFLICT on a live session or mixes the receiver's persisted chunks after a receiver restart. ADR-352 records this deviation from the audit plan's wording. "Send it again" is the safe zero restart.
- **Migration:** install the v23 build over an existing v22 install with transfer history; the app opens without a migration error, and `transfers` has nullable `sourceSizeBytes`, `sourceLastModifiedMs`, `sourcePrefixSha256`.
- **Result 2026-11-05 (migration part):** the v23 debug APK installed over the Infinix X6882B's existing v22 data (`adb install -r` -> Success), the app started, and the chat list still showed `Flash Olive`/`final-check` and `Flash Gecko`/`w1session`. No `FATAL EXCEPTION`, `IllegalStateException`, `SQLiteException` or Room migration error appeared in the app's logcat; the migration is device-verified.
- **Still owed:** the changed-source resume run (needs two phones; the Samsung left USB before this build) and the unchanged-file resume.
- **Source:** `docs/audit/2026-11-03-nectarlink-comparative-review.md` item 3, ADR-352, `SourceIdentityTest`, `RealFlashTransferRepositoryTest` ("a changed source is refused..."), `FlashMigrationsChainTest`, `FlashJvmMigrationsTest`. **Status:** PARTIAL (migration device-verified; changed-file resume device run owed)

---

## 5zzz Design review ? alternative hub admin console (2026-11-05)

These are review checks for the standalone design proposal in `design/server-console/`; they are not product device
tests and do not change the shipped console. Source: `docs/ui/hub-admin-console-redesign.md`,
`design/server-console/README.md`.

### CONSOLE-D01 - Owner reviews the direction
- **Setup:** `cd design/server-console; node scripts/serve.mjs`, open `http://localhost:5182/#/overview` at 1440.
- **Steps:** read the Overview in dark and light; open Devices, Security -> Delegation, Settings, Login; open
  `design/server-console/shots/final/`.
- **Pass:** the owner can say whether the direction is approved, needs changes, or is rejected; no shipped console file
  was changed while reviewing.
- **Source:** `docs/ui/hub-admin-console-redesign.md` sections 2-4. **Status:** PASS (owner approved the direction on
  2026-11-05; ported the same day; the fictional review org/environment was removed from the shipped build).

### CONSOLE-D02 — Desktop composition at 1440
- **Steps:** at 1440x900 inspect Overview, Devices, Invites, Join requests, Organization, Announcements, Audit,
  Security (all tabs), Settings (all tabs), Login.
- **Pass:** the Overview answers its question in the lede; the filled primary is Review 5 requests; all blocks share
  the 1128 px canvas; no card ends short or is stretched over a blank band; Delegation/Trust do not scroll horizontally.
- **Source:** `design/server-console/README.md` section 5. **Status:** TODO

### CONSOLE-D03 — Tablet and phone
- **Setup:** 768x1024 and 390x844, dark and light.
- **Steps:** navigate every route; open the mobile More sheet; deep-link `#/security?tab=delegation` and
  `#/settings?tab=files`; use the Devices status select; scroll the Devices and Audit tables.
- **Pass:** the select shows the active view on a deep link; Production is visible in the mobile brand; the bottom nav
  marks the current page or More; no page-level horizontal scroll; key fields remain on the row subline or in the
  drawer; toasts clear the bottom nav.
- **Source:** `design/server-console/README.md` section 5. **Status:** TODO

### CONSOLE-D04 — Overlays, keyboard and focus
- **Steps:** open the device drawer, approve dialog, invite-created dialog and More sheet; press `g` then
  `o/d/i/r/a/s/t`, `/`, `?`, `j/k`, Enter on a row, Esc on a dialog; check reduced motion in the OS.
- **Pass:** focus is visible and trapped in dialogs; Esc closes; the shortcuts do what the help says; one Tab enters a
  table and j/k moves between rows; with reduced motion the dialog closes immediately and no transition runs.
- **Source:** `design/server-console/README.md` sections 3 and 5. **Status:** TODO

### CONSOLE-D05 — Contrast, type and touch
- **Steps:** inspect text and controls in dark and light; use a 200% browser zoom; measure the smallest supporting text
  and the phone targets.
- **Pass:** normal text is >=4.5:1, large text >=3:1, control outlines >=3:1; no body copy under 12 px; phone actions
  are 40 px (row micro-actions may be 32 px); no truncation at 200%.
- **Source:** `design/server-console/README.md` section 5; Impeccable critique. **Status:** TODO

### CONSOLE-D06 — Prototype actions are honest
- **Steps:** approve a request; check the phone-code box; verify the audit chain; revoke a pending invite; pin/unpin an
  announcement; sign out a session; revoke a device; return to Overview and Audit.
- **Pass:** the approve primary is disabled until the phone-code box is checked; the request disappears; the audit gains
  a matching row and the total increases; a pending invite can be revoked and disappears from Waiting; pin/unpin moves
  the update; the Sessions tab count drops after sign-out; the Overview totals follow the revocation.
- **Source:** `design/server-console/README.md` section 3; `docs/ui/hub-admin-console-redesign.md` section 7.
  **Status:** TODO

### CONSOLE-D07 — Port regression (only after approval)
- **Steps:** port per `design/server-console/README.md` section 7 in an isolated branch; run the existing
  `:server:test` and console Node tests; repeat the existing `HUBU-*` checks that apply.
- **Pass:** the shipped router, CSP-safe DOM, i18n, step-up, error boundaries and print rules still pass; no regression
  in the console web tests; the redesigned screens are browser-checked before merge.
- **Source:** `docs/ui/hub-admin-console-redesign.md` section 10. **Status:** TODO (blocked on owner approval)

---

## RADIO-PATH-01 — Live-link, policy and LAN-dial behaviour on the two stations (2026-11-05)

### Setup
Two paired stations (Android phone + desktop) with the radio gateway connected on both, Profile M confirmed, and **Wi-Fi off on both**. The phone is on the current build containing ADR-354. The desktop may keep Wi-Fi on to use the hub; the phone's Wi-Fi stays off for steps 1-4.

### Steps
1. In the phone's direct chat details, set **Radio fallback** to **Automatic**. Send one short text from the phone. Confirm the desktop receives it and the phone's log has `radio.tx.text`, `radio.rx.ack`.
2. Turn the radio off (or walk out of range) while leaving the gateway switch on. Send a second text from the phone. Watch the next 30 s.
3. Turn the radio back on and let the link reconnect. Do not touch the phone's chat. Watch the outbox retry.
4. In the details sheet set **Radio fallback** to **Never**. Send a third text with Wi-Fi still off. Then send a text from the desktop to the phone.
5. Finally set it back to **Automatic** and send one more text.

### Pass
- Step 1: `radio.path peer=… message=… result=sent policy=AUTO pairKey=true gateway=true connected=true`, then `chat.path … path=radio`; exactly one `radio.tx.text` for the text (retry=false).
- Step 2: the phone's log shows `radio.path … result=not_reachable policy=AUTO pairKey=true gateway=true connected=false`; the outbox does **not** show `radio.tx.text`; the send path does not skip the on-demand LAN attempt (with a remembered route that is an `Auto-connect dialing` line; with no known route `ensureSession` returns at once). There is no ten-minute gap with `chat.path path=none` and no path attempt.
- Step 3: once the link is back, the next retry emits `radio.tx.text` and the text arrives once; no duplicate bubble on the desktop.
- Step 4: `radio.path … result=not_reachable policy=NEVER pairKey=true gateway=true connected=true`; **no** `radio.tx.text` from the phone for the third text; the inbound desktop->phone radio text still appears and is ACKed. The phone may deliver its own text by LAN/hub, but never by radio. With the peer offline, the composer shows **"Radio fallback is off for this chat."** and tapping **Turn on** leaves `Never` and returns the policy to Automatic.
- Step 5: radio is used again and the message arrives once.

### Source
ADR-354, ERROR-985, `docs/network/PRESENCE-CONNECTIONS-PLAN.md` P-2.1, phone log 2026-11-03 18:34-18:39 and 2026-11-05 12:20-12:25.

### Status
PASS (owner, 2026-11-05; core bidirectional text after setting Automatic. Link-down, Never banner and Profile-A UI steps were not separately reported; see Results log.)

---

## XFER-RETRY-02 — Sender Retry resumes durable data and updates both peers (2026-11-09)

- **Setup:** Use the reported platform pair, a stable source file large enough to span many chunks,
  and an existing LAN pairing. Record the build, transfer ID, and both peers' byte counts.
- **Exercise:** Interrupt the connection after the receiver has saved part of the file. Wait for the
  sender to report failure, restore connectivity, and press **Retry** on that same transfer. Repeat
  with the direction reversed where practical.
- **Pass:** The receiver leaves the active state when the attempt ends. Retry uses the same transfer
  identity and skips durable chunks once their ACKs reach the sender, without asking for consent
  again. Record any chunks sent before the ACK arrives. Both peers show resumed progress; the final SHA-256 matches.
  An explicit cancel and a changed source remain distinct from a retryable interruption.
- **Status:** OWED. The local candidate passed 894 host cases (two documented skips), including
  repeat attempts with unchanged saved progress and a delayed-ACK reproduction. Physical devices
  must still verify recovery in both directions, including another interruption before progress moves.

## VOICE-BTN-01..06 — Voice-note recording controls (2026-11-09)

**Status:** OWED on Android and Windows. The chat JVM and Android-host gates passed; no microphone
or gesture on a physical device was exercised.

1. **01 — Hold:** Hold the mic, speak for at least a second and release. One voice note is sent.
2. **02 — Android lock:** Hold, slide up and release. The trailing Send submits the locked take once;
   no unrelated PTT error appears.
3. **03 — Windows lock:** Repeat and confirm the active take is not replaced. Verify both send controls.
4. **04 — Refused start:** With permission denied or the mic owned by a call, hold and slide up. No
   recording panel opens. Restore access and verify the next hold works.
5. **05 — Failed capture:** Force a microphone start error. The UI explains the failure and the next
   attempt can start after the mic is free.
6. **06 — Other controls:** Short tap does not send, slide-left cancels, locked-bar controls work, and
   a received voice note still downloads, plays, pauses and seeks.

## XFER-RETRY-01 — Retrying a restored 0-byte attachment must not kill the app (2026-11-05)

### Setup
The Infinix X6882B that produced `flash-log-1793881521325.txt`, with at least one Failed sending row whose source could not be read (the log had two `send refused … reason=unreadable` rows). The build contains ADR-354/ERROR-984.

### Steps
1. Open **Transfers**, find the Failed row that says the file could not be read (or create one by revoking access to a picked file before sending).
2. Tap **Retry** once. Wait 5 s.
3. Force-stop and reopen the app. Tap **Retry** on the same row again.
4. Repeat once more with a genuinely empty file.

### Pass
- The app never disappears; no `E/CRASH … totalBytes must be > 0` in the log.
- The row stays **Failed** with the same human sentence (`This file is empty…` or `Couldn't read the file…`), and no offer is sent to the peer.
- A readable zero-size picker result (unknown size) that can be measured still sends normally.

### Source
ERROR-984, ADR-354, `core/transfer/.../RealFlashTransferRepository.kt` `relaunchSend`/`executeSend`, test `TransferRefusalAndWordingTest`.

### Status
PASS (owner devices, 2026-11-05; empty-file retry before and after process restart; unreadable-source variant not separately created).

---

## FGS-01 — Foreground service promotion on a cold start (2026-11-05)

### Setup
Infinix X6882B (Transsion/XOS), cold start from the launcher with the radio gateway and mesh enabled.

### Steps
1. Force-stop Flash, then launch it.
2. Within 5 s check the notification shade and the log.
3. Repeat with a transfer queued and with the radio gateway on.

### Pass
- No `RemoteServiceException$ForegroundServiceDidNotStartInTimeException` and no `E/CRASH: uncaught in thread main`.
- The foreground notification appears; the service remains alive for at least 60 s.
- If the device reports the audio keep-alive tier, the FGS type includes media playback where it did before (the later `startAsForeground(transfers)` call may add it).

### Source
ERROR-984 log (2026-10-26 10:29:53), `FlashBackgroundService.onCreate`, ADR-354 note.

### Status
PASS (Infinix cold start, 2026-11-05: foreground service `foregroundId=41`, no FGS exception; transfer-queued variant not repeated).

---

## RADIO-PROFILE-A-01 — Signed cleartext is visibly unavailable (2026-11-05)

### Setup
Current Android app and radio gateway connected, on the Radio screen. A legacy install may already have Profile A selected.

### Steps
1. Open Radio → Settings → Security.
2. Try to select **Profile A (Signed cleartext)**.
3. If the current selection is already Profile A, read the red note and select **Profile M**.
4. Send a short text.

### Pass
- Profile A is dimmed with the **Not supported** badge and cannot be selected.
- A legacy Profile A selection shows the note "Profile A cannot carry Flash chat. Select Profile M; your radio stays connected."
- Profile M can be selected after authorisation; the text goes by radio and no `SIGNED_NOT_ENABLED` is logged.
- The app never offers Profile A as a working chat mode.

### Source
`RadioChatEngine.sendText` Profile-A refusal; `RadioSession.ingestSigned` `SIGNED_NOT_ENABLED`; `RadioChatWiring` has only the peer fingerprint; 2026-11-05 owner report.

### Status
PASS (UI/selection, Infinix 2026-11-05; Profile A dimmed, Not supported, tap does not select; transmit step blocked because the remembered radio was Link lost).

---

## 4zzzzzzzzzzzzzzzzzzzz Chat redesign v2 (CHATUI) - owed after the mock and the port

Source: ADR-355, `design/chat-web/DESIGN.md`, `logs/progress.md` 2026-11-05. None of these have been run; the mock is
not the app.

### CHATUI-01 - Owner review of the web mock
- **Setup:** `cd design/chat-web; npm install; npm run dev` -> http://localhost:5174 (or `npm run build && npm run preview`
  -> :4174).
- **Steps:** at 1440, 768 and 390: read the conversation, type in the composer until the mic becomes send, press the
  kebab to open the wallpaper sheet, switch all five presets and the custom colour, switch light/dark, open Chat
  appearance, press Replay in Motion, then turn Motion off and press Replay again.
- **Pass:** the owner approves the direction (header, composer, wallpapers, icons, motion) or names the changes; the mic
  and send never move the layout; every wallpaper keeps message text readable; reduced motion still changes state with no
  travel.
- **Status:** TODO

### CHATUI-02 - Composer on a phone with the IME, 1 to 6 lines (after the port)
- **Setup:** Android build with the ported composer, two paired phones.
- **Steps:** type one line, then paste six lines; open and close the IME at the bottom of the thread; hold the mic and
  slide to cancel; send a voice note; press Enter on a hardware keyboard.
- **Pass:** the pill grows to six lines and stops; the composer stays above the IME with no jump; the trailing control
  crossfades mic -> send in one slot with no width change; cancel discards and send sends; Enter sends and Shift+Enter
  makes a new line.
- **Status:** TODO

### CHATUI-03 - Wallpaper, whichever store ADR-355 chooses
- **Setup:** one phone (and the desktop if an app-wide setting is chosen).
- **Steps:** set each of the five presets and one custom colour in a chat; kill and relaunch; switch theme; open a second
  chat (per-chat option) or check every chat (app-wide option).
- **Pass:** the chosen wallpaper survives the relaunch; its light and dark variants both apply; bubbles keep AA contrast
  on every preset; the "This chat" / "All chats" scope behaves as labelled (if built).
- **Status:** TODO

### CHATUI-04 - Contrast and 200% font scale (after the port)
- **Setup:** Android with large font / display size 200%, light and dark; a chat with incoming, outgoing, file, voice and
  reply bubbles.
- **Steps:** scroll the thread; open the wallpaper sheet; open Chat appearance.
- **Pass:** no text is clipped; metadata still meets 4.5:1; the bubble tail does not clip text; the composer stays one
  row at 200%.
- **Status:** TODO

### CHATUI-05 - RTL
- **Setup:** Android set to an RTL locale (Arabic or Hebrew), two paired phones.
- **Steps:** open a chat; send and receive; open the wallpaper sheet.
- **Pass:** the bubble scoop mirrors to the sender's side, the header back arrow and the composer order mirror, no icon
  is upside down, and the wallpaper sheet's tiles keep their labels.
- **Status:** TODO

### CHATUI-06 - Reduced motion on a LOW tier handset (after the port)
- **Setup:** a low-end device or the performance tier set to LOW; Android "Remove animations" on.
- **Steps:** type and send, open the wallpaper sheet, switch wallpaper.
- **Pass:** no entrance travel, no scale pops, no sheet rise; state still changes instantly; nothing is left invisible.
- **Status:** TODO

### CHATUI-07 - Desktop window at 100/125/150% and the narrow minimum (after the port)
- **Setup:** Windows desktop build, UI scale 100/125/150%, window at the 640x480 minimum and maximised.
- **Steps:** open a chat in two panes, type six lines, open the wallpaper sheet.
- **Pass:** the composer keeps its 820dp measure centred in a wide window; no horizontal scrollbar; the sheet fits
  inside the conversation pane; the header keeps three actions with the name readable.
- **Status:** TODO

### CHATUI-08 - Overflow menu on both platforms (after the port)
- **Setup:** a 1:1 chat and a v2 group, Android and Windows.
- **Steps:** open the kebab; on the phone check every item; on desktop press Escape and click outside; choose View
  profile, Group info, Group settings, Invite link, Chat appearance; then Mark as unread and Leave group.
- **Pass:** the item list matches `FlashConversationMenuMath` (destructive last, separated); the popover opens under
  the button with 44dp rows; Escape/outside closes; each navigating item opens its surface; the destructive items
  ask for confirmation before doing anything.
- **Status:** TODO

### CHATUI-09 - Peer profile and unpair (after the port)
- **Setup:** two paired phones, one chat open.
- **Steps:** open the profile from the avatar and from the menu; check each row against the real session; tap Shared
  Media & Files; press Unpair this device.
- **Pass:** Connection/Security/Trust/Radio fallback show the live values; shared content opens; unpair asks for
  confirmation, then the peer shows **Not paired** and can no longer deliver (ADR-351).
- **Status:** TODO

### CHATUI-10 - Group info and join requests (after the port)
- **Setup:** a v2 group with 6 members, one unpaired applicant and one paired applicant.
- **Steps:** open Group info; expand a vouched member; Verify, Make Admin and Remove; approve one request and
  decline the other; open Invite people.
- **Pass:** the roster matches the signed roster; a vouched member shows "Added by <name> - not verified" and can be
  verified; removing asks for confirmation and rotates the group code; approve/decline updates the request list and
  the member count; the unpaired applicant is marked "Not paired".
- **Status:** TODO

### CHATUI-11 - Group settings, signed vs device (after the port)
- **Setup:** a v2 group; two devices in it; one admin and one member account.
- **Steps:** as the admin, toggle each rule and change the max size; as the member, open the same page; toggle the
  device switches on both; change the group code.
- **Pass:** rules are read-only for the member with the admin-only sentence; rule changes reach the other device and
  survive a restart (signed); device switches never change the other device; changing the code invalidates old
  invite links and keeps current members.
- **Status:** TODO

### CHATUI-12 - Swarm piece map and delivery lines (after the port)
- **Setup:** a group of three or more devices with group swarm on; a 100 MB+ file; one member offline.
- **Steps:** send the file; watch the sender's map and lines; pause one receiver; bring a holder back; delete the
  source file on the sender and retry sharing.
- **Pass:** the map's verified count matches the progress; the sender reads "Delivered to N of M" and then "You can
  go offline now"; the receiver reads "Getting it from K devices"; an offline holder shows "Offline - n%"; a lost
  source shows "Your file is no longer available. Pick it again to keep sharing"; no piece numbers or peer ids appear.
- **Status:** TODO

### CHATUI-13 - Chat wallpaper persists (ADR-355 option a)
- **Setup:** Android build with the ported chat; a Windows build from the same commit; two chats.
- **Steps:** open a chat, menu > Chat appearance, choose each of the five presets, close and reopen the chat; kill and
  relaunch the app; do the same on the desktop; switch the system to dark and back.
- **Pass:** every chat uses the chosen preset (app-wide); the choice survives a restart on both hosts; each preset has
  its light and its dark ground; message text and timestamps keep their contrast on all five; an unreadable/absent
  stored value falls back to Graphite instead of failing a launch.
- **Status:** PASS 2026-11-05 - Infinix X6882B (Android 14) on the port build. The chosen preset survived a
  force-stop/relaunch and applied to every chat; light and dark grounds were seen (Signal, Sand, custom); `Undo`
  returned to the value the sheet opened with; an unknown stored value still falls back to Graphite (unit test).
  Desktop half not run.
- **Evidence:** `docs/ui/chat-appearance-2026-11-05.png`, `chat-wallpaper-pulse-2026-11-05.png`,
  `chat-wallpaper-dark-2026-11-05.png`.

### CHATUI-14 - Overflow menu and Chat appearance entry
- **Setup:** a 1:1 chat and a v2 group, both hosts.
- **Steps:** open the kebab; confirm the item lists; open Chat appearance; use Search, View profile, Group info, Group
  settings, Invite link and Add members; check destructive items and Escape/outside dismissal.
- **Pass:** the lists match `FlashConversationMenuMath` including Chat appearance; the popover is 252dp with 44dp rows;
  each item opens its surface; destructive items keep their confirmations; the menu is reachable with one thumb and
  dismisses with back/Escape.
- **Status:** PASS 2026-11-05 - 1:1 chat on the Infinix. The menu lists match `FlashConversationMenuMath` (View
  profile, Search, Chat appearance, Revoke trust, Mark as unread, Clear conversation); Chat appearance opens the
  sheet; View profile opens the peer sheet; the popover is 252dp wide with 52dp rows (4dp over the mock - Material's
  minimum height kept, not forced); back dismisses it. Group menu and desktop not run.
- **Evidence:** the session screenshots in the device folder (05, 07, 09).

### CHATUI-15 - Header and composer on a phone
- **Setup:** Android phone, two paired chats; a hardware keyboard for the desktop step.
- **Steps:** type 1 and 6 lines; open/close the IME; clear the draft; hold the mic and slide to cancel; send; open the
  reply dock.
- **Pass:** the three header actions fit with the name and presence; the mic and send share one 44dp slot with a
  crossfade and never move the pill; the pill grows to 6 lines; the IME never overlaps the composer; the reply dock
  matches the design.
- **Status:** PARTIAL 2026-11-05 - Infinix, one 1:1 chat. The three header actions fit beside a 34dp avatar; the
  compact lock no longer clips; a 13-character name fits ("Flash Gazelle"), 14 truncates ("Flash Hedgeh...") - the
  mock's 40dp web buttons vs the app's 48dp touch targets; the send key replaces the mic in the same 44dp slot with
  the IME open and no width jump; the pill focus ring and the 44dp attach disc are visible. Hold-to-record, slide to
  cancel and the locked recording bar were **not** exercised. Desktop not run.
- **Evidence:** `docs/ui/chat-composer-focus-2026-11-05.png`.

### CHATUI-16 - The full icon set at 24dp and 48dp
- **Setup:** Android and Windows builds from the icon commit.
- **Steps:** walk every screen that uses icons (chats list, conversation header/composer, attachments, transfers, nearby,
  settings, hub, calls, radio) at default and large font/UI scale; single out the nav row and the call controls.
- **Pass:** no glyph reads as a different symbol from before; stroke weight is even next to the chat glyphs; nothing
  clips its frame at 48dp; `settings` still reads as a cog, `mic_off`/`video_off` have a clear slash, and the four nav
  glyphs match the chat hand.
- **Status:** TODO - icons were seen incidentally in the nav bar, chat list, header, composer and profile sheet and
  read coherently at 24dp; the full screen walk (calls, radio, hub, transfers) at 24/48dp and large font is owed.


## Hub organizational workspace redesign — 2026-11-06

Source for all cases: `docs/ui/hub-workspace-redesign.md` (UI-058). Native fixture rendering is visual evidence,
not a substitute for the following real-host checks. No phone was operated in this session.

### HUBWORK-01 — Roles and actions on Android
- Setup: enrolled phone, accounts for member, department head and administrator.
- Steps: open Hub; inspect organization/role; visit all four sections; publish for each allowed audience; open a
  person and Message; exercise conditional Call, group Open/Join/Request/Pending and management where authorized.
- Pass: role matches enrollment; only supported/authorized controls appear; actions complete through their existing
  flows; no unauthorized audience is offered; unread announcements and draft/error recovery still work.
- Status: TODO.

### HUBWORK-02 — Connection and recovery states
- Setup: enrolled phone with a synced directory, plus a never-synced profile.
- Steps: disconnect/reconnect network; refresh; inspect the connection sheet; load groups during a failure; retry.
- Pass: cached content remains usable; loading, offline and failures are explicit; retry/refresh work; connecting
  does not claim Connected; expired/revoked access retains the required recovery action.
- Status: TODO.

### HUBWORK-03 — Desktop layout and navigation
- Setup: Windows app enrolled in a hub with people, announcements and departments.
- Steps: resize from 640x480 to 1440x900; select/close people, announcements and departments; search and clear search;
  switch Hub/Chats; operate controls with keyboard.
- Pass: no blank reserved detail pane before selection; details and lists remain usable; selection/back/search work;
  existing app rail stays visible; no keyboard trap or clipped primary action.
- Status: TODO.

### HUBWORK-04 — Accessible phone layouts
- Setup: Android phone with TalkBack, light/dark themes, 100% and 200% font size, reduced motion; long organization and
  department names in the directory.
- Steps: read the header, traverse section tabs, open a person/department, search, refresh; rotate to landscape.
- Pass: names/role/status readable, controls reachable, selected tab announced, connection changes spoken politely;
  no overlapping hit targets, hidden primary action or unwanted movement under reduced motion.
- Native-render finding: the existing shared bottom bar clips its labels at 200% font; fixed-size avatar initials also clip. Hub header and colleague names were repaired. Verify on a real phone before assigning the shared-shell follow-up.
- Status: TODO.

### HUBWORK-05 — Content and lifecycle regression
- Setup: populated hub on Android and Windows.
- Steps: scroll each section; open/close a detail; switch sections; background and return; exercise notification deep
  links, pending group requests, announcement edit/pin/delete and failed-post retry.
- Pass: list positions/selection behave consistently; read marking only follows visible announcements; drafts survive
  failure; no duplicate conversation/join action; existing privacy and link-confirmation behavior is preserved.
- Status: TODO.


## Existing Transfers/Nearby component refinement — 2026-11-06

Source: `docs/ui/transfers-nearby-refinement.md` (UI-047/048). The earlier workspace redesign was rejected and rolled back. Native sample renders do not establish real network or accessibility correctness.

### TABREF-01 — Transfer states and actions on devices
- Setup: Android + Windows, two physical peers; incoming, queued, moving, paused, failed, cancelled and completed transfers; group file with holder/wait states.
- Steps: accept/decline; pause/resume singly and in bulk; cancel sent/received files; dismiss/confirm group cancellation; retry a failure; dismiss cancelled rows; clear failures/history; open/share received files. Disconnect/reconnect; test 0-byte and long-name files; switch tabs during transfer.
- Pass: original control placement and callbacks preserved; actions affect the intended file; only retryable rows offer Retry; errors/wait reasons readable; progress and status remain truthful; send/group confirmations preserved; last row clears shell inset.
- Status: PARTIAL 2026-11-08 (ERROR-1012) — two phones, 2.2.0 debug build, direct 1:1 path only. Verified:
  incoming "Awaiting your acceptance", Accept/Decline; moving with %/speed/ETA; pause from the sender
  (receiver showed "paused by sender") and resume; completed 512 MB transfer with matching SHA-256;
  the existing empty-file Failed row still offers Retry with its sentence; 1 MB and 512 MB files landed in
  `FlashReceived/Other` and open from the bubble. **Not exercised:** group/swarm holder-wait states, queued,
  cancelled, bulk pause/resume, clear failures/history, long-name/0-byte new sends, tab switching during a
  transfer, Windows host. **Defects:** a waiting-for-acceptance row read "Paused (Tap to resume)" before any
  pause, and two already-delivered files flipped from Sent to "Failed to send" after the revoke. Group
  confirmations were not run. The case cannot be marked PASS until the group and cancel/bulk halves exist.
  **Retest 2026-11-08 (second run, fixed APK `77b1e108…`, direct 1:1 Android slice):** the 8 MiB
  `rel22-retest.bin` offer showed `Waiting for the other device to accept` / `Awaiting acceptance` with
  only **Cancel transfer** (no Pause, no Resume) for ~46 s; the receiver accepted, the sender completed
  (`transfer.summary result=completed durationMs=48370`), the receiver logged `chunkVerified=true
  wholeFile=MATCH`, SHA-256 `918c4b1f…12ac7` matched on both, and after the offline revoke the completed
  file stayed **Sent** on the sender and completed on the receiver — never Failed or Retry. The two
  ERROR-1012 defects are therefore fixed on this slice; the group/cancel/bulk/Windows halves remain why
  the case is not PASS. Evidence: `retest-20261108T121940Z\phone-report.md`.

### TABREF-02 — Discovery, trust and connection states on devices
- Setup: Android + Windows, verified/unverified saved peers, colleague and newly discovered peer; hosts with Call/Verify/manual-connect callbacks present and absent.
- Steps: Pair / Message / Chat, Call where supported, Verify again, Revoke through existing host flow; scan network (running/done/refused); connect by IP; quiet network for 30 seconds; pause discovery; turn network off; run all pairing consent/expiry outcomes.
- Pass: original explicit actions remain visible in rectangular tile buttons and target correct peers; paired tiles resize from one to three columns; names/device-kind badges fit; legacy pairing remains Not verified; saved pairings do not claim current presence; quiet hint/results/actions retain timing and availability; pairing consent unchanged.
- Status: PARTIAL 2026-11-08 — two Android phones, 2.2.0 debug build. Verified on both: the identity header
  (name, short id, port), discovered row with LAN/Phone badges and rectangular **Pair**, paired rows with
  **Chat** + three-dot menu, "Scanning… · N paired", a completed scan, and the pairing consent card on the
  responder (code + "Accept only if …" + Accept/Decline). Paired tiles fit as one row at 360–384 dp; the
  one-to-three-column resize was not observed. **Not exercised:** Connect by IP, the 30-second quiet hint,
  pause discovery, network off, a colleague/unverified saved peer, an absent-callback host, Windows. The
  initiator consent-card defect is ERROR-1010 (SECAUD-22); this case does not claim pairing consent
  unchanged until it is fixed.

### TABREF-03 — Component layout, accessibility and lifecycle
- Setup: both tabs, 320–1440 dp widths, short landscape, long names/non-Latin names, 100%/200% text, light/dark, TalkBack, keyboard and reduced motion.
- Steps: inspect every page/row state; traverse actions; resize and rotate; scroll and return after tab switches; exercise dialogs; inspect loading placeholders and error recovery.
- Pass: compact original design remains recognizable; names/status wrap; controls are 48 dp and reachable without overlapping; heading/action semantics useful; no unexpected animation or lost list position. Existing shared shell label clipping at 200% text is tracked by HUBWORK-04.
- Status: PARTIAL 2026-11-08 — at the two phones' default widths (Infinix 360×820 dp @480 dpi, Samsung
  384×853 dp @300 dpi after its display-size override), the compact design is recognizable, long labels
  wrapped, and the interactive nodes measured 48 dp (Samsung's 90 px at 1.875 density; Infinix's 144 px at
  3.0). The three-dot menu and pairing card were reachable with the accessibility tree, and no crash or
  lost list position was seen across Chats/Nearby/Settings. **Not exercised:** 320 dp and 1440 dp widths,
  short landscape, 100%/200% font, light/dark contrast at 200%, TalkBack, keyboard, reduced motion,
  Windows. These are why the case is not PASS.


## 2026-11-07 — compact tabs and categorized received files

### TABREF-04 — Laptop density and paired menu
- Setup. Windows laptop at default and increased display/font scale, Android narrow phone. Paired verified and unverified devices.
- Exercise. Inspect Transfers and Nearby headers, compare with Chats/Hub/Settings, resize the tile grid, open the three-dot menu with pointer and keyboard, copy the device ID, verify when eligible and revoke a test pairing. Open a chat and start its existing call action.
- Pass. Normal tiles use a single action row. Expanded fonts wrap cleanly. The menu is anchored, dismisses and routes actions to the correct peer. All supported transfer/discovery states remain accessible.
- Status. BLOCKED 2026-11-08 — no Windows laptop was available in this session. The Android narrow-phone
  half was observed incidentally (single action row, three-dot menu, Revoke through the conversation menu),
  but the laptop density/expanded-font/pointer/keyboard checks and the paired-menu routing comparison were
  not run, so no partial PASS is claimed.

### RECEIVE-CAT-01 — File types and custom receive folder
- Setup. Two paired devices and a Hub account, Android and Windows. Use a custom desktop save location with a pre-existing personal file in Images.
- Exercise. Receive images, videos, audio, a document, an archive and a folder over direct, Hub and swarm paths where supported. Receive duplicate names concurrently. Pause and resume an in-progress file from an older build. Open/share completed files and use the received-files clear action only in the disposable test folder.
- Pass. New files land in their categories, folder structure survives, duplicate names receive suffixes, chat/history point to real bytes, legacy transfers still resume and the personal file survives clear.
- Status. PARTIAL 2026-11-08 — direct Android→Android path only, 2.2.0 debug build. A 1,048,576-byte
  `.bin` and a 536,870,912-byte `.bin` both landed in
  `files/FlashReceived/Other/` on the Samsung (no custom folder), and both matched the sender's SHA-256
  exactly (`07023baa…` and `579e9e4b…`); the chat bubbles opened the received files. **Not exercised:**
  images/video/audio/document/archive, duplicate-name suffixes, Hub and swarm paths, custom receive
  folder, pausing from an older build, Clear received files, Windows. The `.bin` category "Other" is a
  real result, not the full category matrix.

### RECEIVE-CAT-02 — Voice clip durability and restart
- Setup. Android and Windows peers with Hub-only and direct delivery available. Use disposable recordings.
- Exercise. Send/receive a voice message over each route, restart Flash, and play the received and sent copies. Check the received category and share/open via the normal UI. Simulate a placement failure in an isolated test destination and retry.
- Pass. Received clips are in Voice messages, newly submitted recordings survive the recording cache lifetime, duplicates coexist, and a failed direct placement still points to the retained file.
- Status. TODO.

## 2026-11-07 — Hub rollout review follow-up

Source. `docs/audit/2026-11-07-hub-feature-readiness.md`. Reuse `HUBR-03`, `ORGT-04/12/14`, `ANN-01/10/11`, `CONSOLE-D02..07`, and `HUBWORK-01..05` for existing drills.

### HUBREADY-01 — Multi-department head paging and search
- Setup. A head assigned to departments A and B, with members, invites and announcements in both and enough newer rows from department C to fill a page. Include a head assigned only to A and an org admin as controls.
- Exercise. Sign in through the console, use list, search, page and department filters, and open direct links to out-of-scope resources.
- Pass. A and B appear in the multi-department head's permitted views. Department C is excluded from items, counts and cursors. Explicit in-scope filters work. The single-department and org-admin controls retain their access.
- Status. TODO.

### HUBREADY-02 — Restore with matching, absent and mismatched data keys
- Setup. A disposable Hub snapshot with a sealed mailbox row, a TOTP admin, a pending sealed file and a revoked device. Store the matching data key separately.
- Exercise. Restore with the matching key. Repeat with the key missing and with a different valid-format key. Use a fresh disposable destination for each case.
- Pass. A matching restore preserves admin sign-in, queued delivery, file integrity and revocation. Missing or mismatched keys are reported before serving and never silently replace the key for existing sealed data.
- Status. TODO.

### HUBREADY-03 — Queued group delivery after removal
- Setup. Three enrolled group members, with one offline. Send a group message and file while they are offline and verify the queue. Remove that device from the group while keeping it enrolled.
- Exercise. Reconnect the former member, send again from an active member and inspect the recipient traffic, sender outcome and file read response.
- Pass. No new group messages arrive and pending file downloads are refused. Pre-removal mailbox rows follow the documented policy. If removal cuts off undelivered data, those rows are retired without sending their payload or reporting delivery.
- Status. TODO.

### HUBREADY-04 — Signed revocation relay with the Hub unreachable
- Setup. Three enrolled peers with fresh offline leases and TLS LAN sessions. Use an Android and desktop for A and B and repeat with the roles switched. Keep B and C cut off from the Hub. Revoke C by device ID and sync only A.
- Exercise. Connect A and B and look for `org.revocation.lan result=APPLIED` on B. Repeat with an already connected pair and allow the ten-minute rate window plus the next poll. Restart B offline. Attempt an organisation-only send and linked-group traffic from C. Repeat with a stale and invalid update, and with an old peer that has no `rvg1`.
- Pass. B denies C's organisation trust and linked-group traffic before and after restart. Stale and invalid lists do not change that decision. Check direct manual pairing separately under its existing policy. With a root-signed delegation cutoff, previously certified A and B can relay the cutoff while the lease remains valid.
- Status. TODO on physical hosts. Automated signed-cache, TLS binding, exchange and roster cases run separately.

### HUBREADY-05 — Console provisioning, recovery and join confirmation on a real Hub
- Setup. An isolated Hub with a production-style root and delegation, an organisation admin, two departments, an enrolled device, a join request and enough announcements for multiple pages.
- Exercise. Create a head using the console's browser confirmation key and one-time credentials. Sign in as the head, confirm restricted routes and actions, then change the head's departments while that browser is open and refresh its session. Cancel and then confirm a join request. Import a stale, wrong-signed and valid root-signed revocation list. Verify older announcements and Overview audit status at narrow and wide widths.
- Pass. The console shows only scoped data and actions. One-time credentials work for the head. The cancelled approval does not change membership. The signed-list import requires step-up and only the newer root-signed list installs. Announcement pages retain all tied entries and display their shown count.
- Status. TODO. Isolated Chrome fixture exercised UI wiring and server tests covered the routes. Real Hub acceptance remains owed.

### REL22-01 — Submitted voice recordings are excluded from Android backups

- Setup. Use disposable Android 11 and Android 12+ installs. Send a voice recording and confirm it plays from the original conversation after restart.
- Exercise. Use the legacy Auto Backup path on Android 11, then cloud backup and device-to-device transfer on Android 12+. Inspect the restored app files.
- Pass. No file below `files/sent` reaches the restore destination. The original phone still plays the submitted recording.
- Source. SEC-NEW-02 and ADR-356. Status: BLOCKED 2026-11-08 — requires an Android 11 legacy Auto Backup
  run and a cloud/device-to-device restore on Android 12+; no disposable installs or backup accounts were
  available, and backup/restore is out of scope for this session. Not attempted.

### REL22-02 — Offline root revocation on the beta distribution

- Setup. Enrol three disposable devices on a test Hub. Give them a shared group. Queue a group message and direct message for a device that is offline.
- Exercise. Stop the Hub, drop a newer root-signed revocation list naming the offline device into `revocations/`, and restart. Repeat on a copy using the device's current certificate serial. Check the group roster and queued copies immediately. Restart again.
- Pass. The revoked member is absent from the directory and roster at first access and after restart. The group copy is retired and the direct copy follows the direct-mail retention policy. The unaffected member stays in the group.
- Source. SEC-NEW-01 and ADR-358. Status: BLOCKED 2026-11-08 — requires the isolated test Hub with a
  root-signed revocation drop and three enrolled devices. The session was restricted to the two USB
  phones and no Hub deployment was authorized or touched. Automated `HubServicesTest` still covers the
  logic; the real-host drill remains owed.

### REL22-03 — Device moves and multi-department approvals in the browser

- Setup. Test Hub with an organisation admin who has a browser confirmation key, a multi-department head, and a device with a pending join request.
- Exercise. Cancel a move, then confirm a move through the device drawer, a bulk action, and department membership editing. As the head, try to approve the request after the requester has moved out of the head's scope. Edit a head-authored announcement in each assigned department.
- Pass. Cancelling changes no data. Every move requires a fresh confirmation. The old bearer and session are retired on scope change. Out-of-scope approval fails, and in-scope announcement edits succeed.
- Source. SEC-NEW-03/04/08. Status: BLOCKED 2026-11-08 — requires the isolated test Hub, an organisation
  admin with a browser confirmation key, a multi-department head and a pending join request. No browser or
  Hub session was in scope; the two phones alone cannot exercise it. Route coverage remains automated.

### REL22-04 — Published beta resolves from the current JitPack coordinate

- Setup. Empty Maven cache for Flash modules and an external Android/JVM consumer on JDK 17.
- Exercise. Build with `com.github.Soko-Aerial.Flash` and tag `v2.2.0-beta.3` using JitPack, Google and Maven Central. Use the umbrella engine, calling UI and the granular messaging API.
- Pass. Both platforms compile. The WebRTC track and enterprise join result are visible through their published dependencies.
- Source. Release audit and `docs/release-build.md`. Status: PASS 2026-11-08 — JitPack published
  57 modules from `13e0fa3f` under `v2.2.0-beta.3`. A separate JDK 17 build compiled the Android
  and JVM consumers against the public coordinate, including the WebRTC and enterprise types.
  The beta.2 Maven ZIP is also available on GitHub.

### REL22-05 — PTT sends the first packet of a new burst

- Setup. A paired and an unpaired peer on the same LAN. Connect the paired peer for PTT.
- Exercise. Begin a burst and speak as soon as capture starts. Stop and start another burst with a different opening word.
- Pass. The paired listener hears the opening syllable on both bursts. Old audio does not carry into the second burst and the unpaired device receives no PTT audio.
- Source. ERROR-975 and `40375e14`. Status: BLOCKED 2026-11-08 — the pass condition is audible ("the
  listener hears the opening syllable"), so it needs two physically paired peers, live microphones and a
  person listening. No audio observation is possible in this session; the test pair was revoked after the
  W1 runs. The first-packet ordering remains host-tested only.


## 2026-11-12 — Phases 1–5 UI/UX polish verification (`UXPOL-01..11`)

Added after the Phases 1–5 cross-platform UI/UX polish pass across `:ui:theme`, `:ui:chat`, `:ui:callui`, `:ui:platform-shims`, `:app`, and `:desktop`. All cases below are host-verified by unit/render/wiring tests only and still require physical Android and Windows device checks.

### UXPOL-01 — Light/dark theme tokens, quoted reply contrast, avatar scaling, launch splash & video player error
- **Setup:** Android phone + Windows desktop in both Light and Dark themes (plus Dynamic Accent enabled and OS Reduced Motion toggled on); conversation containing outgoing and incoming quoted replies, single-initial avatars at multiple sizes, and an unplayable/corrupt video attachment.
- **Steps:**
  1. Inspect outgoing and incoming `FlashQuotedReplyCard` bubbles in Light and Dark modes.
  2. Cold-launch the app with Reduced Motion enabled (`FlashTheme.motion.reduceMotion = true`).
  3. Open a broken video attachment in `FlashVideoPlayer`.
- **Pass:**
  - Outgoing and incoming quoted reply sender names, accent bars, and snippet texts are clearly legible (`>= 4.5:1` contrast; no white-on-light-bubble washout).
  - Error texts (`textError`), tertiary timestamps (`textTertiary`/`chatTextTimestamp`), and dynamic accent fills/links remain readable across surfaces; avatar initials scale proportionally without clipping.
  - Launch splash exits immediately (`ExitTransition.None`, 0 ms fade) under Reduced Motion.
  - Video player hides the centered Play button and bottom scrubber on error while keeping the top `Close` bar visible and rendering a `>= 48 dp` `"Open in system player"` button.
- **Status:** TODO

### UXPOL-02 — Radio Gateway PTT contrast, Listen/Profile M semantics & bottom inset scroll
- **Setup:** Android phone with TalkBack enabled (Light and Dark modes) and a Radio Gateway controller/device state showing Listen switch, PTT button, Profile M un-authorised state, `"Coming later"` / `"Not supported"` rows, and hidden bottom dock.
- **Steps:**
  1. Open Radio Gateway in Light and Dark modes, scroll to the bottom, and toggle Listen and PTT (ready, talking, disabled/no-link states).
  2. Inspect un-authorised Profile M, `"Coming later"`, and Profile A preview rows with TalkBack.
- **Pass:**
  - PTT button and `"Talking"`/`"No link"` status pills remain clearly legible in both Light and Dark modes (`accentFill`/`onAccentFill` and `accentSecondary` ink); `CHECKLIST_STEP_2` uses `→` (no `?` or `->`).
  - Listen switch and authorisation toggles announce `Switch` role; un-authorised Profile M is not announced as `selected = true` and prompts authorisation; `"Coming later"` and `"Not supported"` rows are announced disabled and ignore clicks.
  - Bottom list content scrolls clear of the system/navigation bottom inset when the bottom dock is hidden.
- **Status:** TODO

### UXPOL-03 — Settings no-dead-rows, collapsed Advanced section, search & Transsion theme
- **Setup:** Android phone (including a Transsion device or pending `TranssionSetupGuide`) and Windows desktop.
- **Steps:**
  1. Open Settings on both Android and Desktop; verify initial collapse state of `Advanced & Power` (`Section.ADVANCED`).
  2. Tap `Encryption`, `Trusted peers`, and `Save location` on both platforms; verify Android-only rows (`Haptics`, `Battery optimization`) on Desktop.
  3. Expand `Advanced & Power` and toggle `Group file sharing (swarm, experimental)`, `Performance mode` chips, and `Discovery mode`.
  4. Search `"battery"`, `"Unrestricted battery"`, and a query matching no rows; tap the search Clear (`X`) button; open `TranssionGuideDialog` in Light and Dark modes.
- **Pass:**
  - `Advanced & Power` starts collapsed; `Performance mode` chips wrap cleanly without `packets/s` jargon; `Help share group files` and `Keep finished files available for others` disable/indent under the master swarm toggle.
  - Every clickable row acts (`Encryption` opens `FlashEncryptionSheet`, `Trusted peers` switches to `NearbyDevices`); Android `Save location` is read-only (`App storage / FlashReceived`) with no dead tap; Desktop hides `Haptics` and `Battery optimization` and opens `JFileChooser` for `Save location`.
  - Search hides empty sections, returns only `Network` for `"Unrestricted battery"` and `Network` + `Advanced & Power` for `"battery"`, and clears via a `>= 48 dp` Clear target.
  - `TranssionGuideDialog` follows user Light/Dark/Dynamic Accent `FlashTheme`.
- **Status:** TODO

### UXPOL-04 — Hub `bottomInset`, visual announcement truncation & people search
- **Setup:** Android phone + Windows desktop enrolled in a Hub with long multi-line announcements and a populated directory.
- **Steps:**
  1. Scroll Hub News/People/Org lists to the very bottom on Android (with floating bottom bar) and Desktop.
  2. Inspect short vs visually overflowing announcements in `FlashAnnouncementCard`.
  3. Search in People (`searchHits` loading state) and press system/UI Back; inspect `PERSON_UNPAIRED_FOOTER`.
- **Pass:**
  - Last Hub item clears the floating bottom bar (`bottomInset`) cleanly.
  - `"Read more"` appears only on announcements that visually overflow; `allPeople` does not flash momentarily while search results are loading; Back exits search consistently; unpaired footer directs users to `Settings → Enterprise & Organization` (`"Messages through the hub"`).
- **Status:** TODO

### UXPOL-05 — Android 840–907 dp two-pane layout, Back handling, deferred notifications, Quick Tile & Widget
- **Setup:** Android tablet/foldable or resizable window at 840–907 dp width (and a standard phone), with `POST_NOTIFICATIONS` ungranted on first launch, Quick Settings tile added, and home-screen widget placed.
- **Steps:**
  1. Cold-launch the app without notification permission; watch the splash finish and observe the notification prompt; decline permanently and re-check on resume.
  2. Resize or open on an 840–907 dp screen; switch across Chats, Transfers, Nearby, Hub, and Settings; tap a conversation, use system Back, and tap `ChatList` on the Medium navigation rail.
  3. Share a file or `file://` URI into Flash via `ACTION_SEND` or tap the widget send icon; toggle the Quick Settings tile.
- **Pass:**
  - Cold start never pops a raw system notification dialog during launch; after splash settles, an inline rationale banner (`Allow` / `Not now`) appears, and permanent denial offers `Open Settings` (`ACTION_APP_NOTIFICATION_SETTINGS`) refreshed in `onResume`.
  - 840–907 dp width enters two-pane mode (`320 dp` list + detail pane); `Settings` occupies full width; non-chat placeholders show tab-specific headers without `"Find devices"` on `NearbyDevices`/`Hub`/`Settings`; Medium rail `ChatList` tap and gated `BackHandler` clear active selections cleanly.
  - `ACTION_SEND` / `flash://` / `SHORTCUT_*` skip the launch splash (`singleTop`); rejected `file://` URIs display toast feedback; widget send action opens the send flow; Quick Tile toggles 2-state `Active (Discoverable)` ↔ `Off` (`GHOST` reports active) with plain-text subtitles; notifications use `ic_notification_flash`.
- **Status:** TODO

### UXPOL-06 — Desktop DnD off-screen guard, share-to-group, keyboard shortcuts, toast reposition & foreground notifications
- **Setup:** Windows desktop app on primary and secondary/compact monitor bounds, with an active chat, a trusted group, and a paired peer sending messages/files/calls.
- **Steps:**
  1. Open a chat, then switch to `Transfers` or `Settings` and drag-and-drop a file onto the window; also drop an empty folder onto an open chat.
  2. Share files directly to a trusted group; test `Esc` priority (closing overlays/search/detail before chat), `Ctrl+1..4`, `Ctrl+5`/`Ctrl+T` (enrolled vs non-enrolled), sidebar tooltips/profile target, and `NearbyDetailPane` actions.
  3. Trigger a transfer toast near the bottom-right edge and vary toast height; receive a transfer/call/pairing event while the Desktop window is foreground and active vs minimized/unfocused.
- **Pass:**
  - Dropping a file while another tab is active never silently sends to the off-screen chat; dropping an empty folder shows `EMPTY_FOLDER_SHARE_MESSAGE`.
  - Direct group share delivers to the trusted group; `Settings` and `Hub` occupy full width; `Esc` and `Ctrl+1..5`/`Ctrl+T` route cleanly; sidebar items expose tooltips and `>= 48 dp` profile button.
  - Transfer toast repositions upward cleanly inside `maximumWindowBounds` without clipping off-screen; OS notifications for transfers, ringing calls, and pairing requests are suppressed while the Desktop window is foreground and active, and appear when unfocused.
- **Status:** TODO

### UXPOL-07 — Pairing phase mapping, failure recovery, local IPv4 & peer details clarity
- **Setup:** Two devices (Android + Android or Android + Windows) on the same LAN, plus an offline/unreachable IP test target.
- **Steps:**
  1. Initiate pairing and observe `AwaitingPeerNonce`/`AwaitingPeerReveal`, `RequestReceived`, `AwaitingPeerConfirmation`, and a forced failure/decline/expiry.
  2. Open `Nearby` with radios on and off, run a manual scan with 0 peers, open `Connect by IP` and submit an unreachable IP/port, and open `FlashPeerDetailsSheet` for a `Reachable` peer.
  3. Attempt `"Unpair device"` from `Nearby` and from `FlashPeerDetailsSheet`.
- **Pass:**
  - No bogus `"000 000"` code or false waiting card appears during `AwaitingPeerNonce`/`AwaitingPeerReveal`; `RequestReceived` and `AwaitingPeerConfirmation` cannot be dismissed by outside tap or Back; `Failed`/`Declined`/`Expired` show `"Try again"` and `"Close"` with `failureReason`.
  - `Nearby` displays the local IPv4/port (`localAddressLabel`), labeled `"Connect by IP"` button, dismissible scan caption, immediate quiet-network hint on 0-peer manual scan, and `"Open Wi-Fi Settings"` when radios are off.
  - `Connect by IP` uses numeric port input and retains typed fields on failure; `Reachable` peer details read `"Connects when you send"` with plain-language `"Verify pairing"` / `"Radio fallback"` descriptions; `"Unpair device"` requires `FlashConfirmHost` confirmation.
- **Status:** TODO

### UXPOL-08 — Transfers `Verifying` state, receive-cancel confirmation, split Clear & two-pane inspection
- **Setup:** Two peers transferring a multi-hundred-MB file (plus failed and cancelled history rows) on Android and Desktop (wide/two-pane and narrow).
- **Steps:**
  1. Observe the receiver during whole-file integrity verification (`DomainState.Verifying`) and observe `Queued` rows.
  2. Tap Cancel on an active inbound receive vs an outbound send, and decline an incoming offer; tap `"Clear cancelled"` and `"Clear failed"` separately.
  3. Inspect sizes/speeds, tap a transfer row in wide/two-pane mode, and trigger a load error (`FlashErrorState`).
- **Pass:**
  - `Verifying` rows display `"Verifying file…"` with zeroed speed/ETA, are excluded from `aggregateSpeed`, and hide Pause/Resume buttons (as do `Queued` rows).
  - Cancelling an active inbound receive prompts confirmation (`FlashCancelCopy`); `Decline`, `Cancel`, and `Dismiss` use distinct icons/semantics; `"Clear cancelled"` and `"Clear failed"` clear only their respective buckets.
  - File sizes/speeds use consistent decimal SI units (`MB` / `MB/s`) with `done / total · %`; two-pane selection opens `detailPane` with plain-language labels and non-colliding ellipsis on long `"Saved To"` paths.
- **Status:** TODO

### UXPOL-09 — Calling stats pill, PiP top scrim, share picker & Android PTT scrim
- **Setup:** 1:1 and group video calls on Android and Desktop (including `1.3x+` font scale at 360 dp width), screen share, and an active Android PTT session.
- **Steps:**
  1. In a video call, inspect the top peer header, `120 dp` PiP overlay, and `FlashShareIndicator` banner; tap the signal-quality pill to open `CallPanel.STATS` (including when `rttMs == null`).
  2. Check control dock layout at 360 dp normal vs `1.5x` font scale and with `audioRoutes.needsPicker == true`; start screen share on Android (`usesSystemPicker == true`).
  3. End a call (`ENDED`) and tap `X` or Back immediately; separately start an Android PTT session and tap behind the card and press Back.
- **Pass:**
  - `FlashShareIndicator` docks above the video canvas without overlapping the PiP or top-start header; top `160 dp` gradient scrim and trailing padding keep the header clear of PiP.
  - Signal-quality pill opens scrollable `CallPanel.STATS` with no fabricated `"<1 ms"` when `rttMs == null`; control dock fits cleanly at 360 dp, wraps into 2 balanced rows at `1.3x+` font scale, and shows the chevron cue when audio route picker is available; Android screen share jumps directly to the system picker when `presenterId == null`.
  - `ENDED` call dismisses immediately (`dismissedEndedCallId`); Android `PttSessionOverlay` blocks clicks on underlying UI, stops PTT on Back, caps card width at `400 dp`, renders `>= 48 dp` `Stop`/`Leave`, and displays `Good`/`Fair`/`Weak signal` labels.
- **Status:** TODO

### UXPOL-10 — Voice lock hint, single playback, delete confirmations, emoji picker, reactor sheet & media/attachments
- **Setup:** Android phone and Windows desktop with an active conversation containing voice notes, images with captions, files, failed messages, and reacted messages.
- **Steps:**
  1. Tap the mic briefly (`<500 ms`), hold and observe lock hint, lock recording, and test `Enter` key on Android soft keyboard vs Desktop; play a voice note in chat and then play another in `SharedContentSheet` (`SharedAudioRow`), and try scrubbing an undownloaded voice note.
  2. Trigger `Clear chat`, multi-select `Delete`, and context-menu `Delete` / `Delete for everyone`.
  3. Open `"More reactions"` (`FlashExtendedEmojiPickerSheet`), long-press a reaction chip / tap `+N` (`FlashReactionsDetailSheet`), open context menu on an image-only message, and single-forward a message.
  4. Stage up to 10 attachments (`OpenMultipleDocuments` on Android), inspect thumbnails and send; open `FlashMediaViewer` (caption, `Save`/`Share`/`Forward`, desktop `←`/`→`/`Esc`), `FlashSharedContentSheet` tabs/undownloaded file tap, `FlashGroupHistoryCard`/`FlashHubNotice` scroll position, and swipe-to-reply on incoming bubbles.
- **Pass:**
  - Short tap shows `"Hold to record"` feedback; holding shows `"↑ Slide up to lock"` pill; once `FlashVoiceTrailingSendButton` appears, the redundant in-bar Send hides; Android `Enter` inserts newline while Desktop `Enter` sends; starting a second voice note pauses the first across chat and `SharedAudioRow`; scrubbing is disabled until `Downloaded`.
  - All 4 destructive chat actions require `FlashConfirmHost` confirmation.
  - Extended emoji picker and reactor detail sheet (with emoji filter tabs) open and behave cleanly; `"Copy Text"` is hidden on blank messages and uses `FlashIcons.Copy`; single-message Forward works via multi-forward; focus overlay scrolls cleanly on tall messages.
  - Staging tray accepts up to 10 items, renders thumbnails with `48 dp` remove buttons, and clears on enqueue; `FlashMediaViewer` shows captions and labeled actions + desktop arrow/Esc keys; `FlashGroupHistoryCard`/`FlashHubNotice` render at the top of `LazyColumn(reverseLayout = true)` without breaking scroll-to-bottom (`isAtBottom`).
- **Status:** TODO

### UXPOL-11 — Chat list declutter, search drawer, right-click menu & group sheets
- **Setup:** Android phone (`<408 dp` narrow width) and Windows desktop with paired peers, existing groups (admin and non-admin), archived chats, and empty-peer state.
- **Steps:**
  1. Inspect `FlashChatListTopBar`, group rows (with online badge), archived row alignment, and narrow (`<408 dp`) multi-select toolbar (`Pin`/`Unpin`, `Mute`/`Unmute`, `Delete`).
  2. On Desktop, right-click a chat row and right-click an image tile inside a conversation.
  3. Open chat search with zero chats/recents, then on 360 dp width toggle `All matches` / `Hide list`.
  4. Open `New group` / `Add members` with 0 peers and with >10 peers, `Leave group` with >5 `eligibleSuccessors`, `Group members` sheet (`Promote`/`Demote`/`Remove`), `Group settings` steppers, and `Group invite` / conversation menu.
- **Pass:**
  - Group rows show `FlashGroupAvatar` without an overlapping `FlashPresenceDot`; Archived medallion/divider aligns with chat rows; narrow multi-select bar fits `>= 48 dp` targets without clipping `"N selected"` and gates bulk/single delete behind `FlashConfirmHost`.
  - Desktop right-click opens the row menu on chat rows and the bubble context menu on image tiles.
  - Search auto-focuses, offers Clear (`X`), shows empty state instead of blank screen when empty, and keeps 2-row `FlashChatSearchBar` + drawer toggle clickable at 360 dp.
  - Group member sheets cap list height (`<= 280 dp`), offer `"Find devices"` when empty, scroll all `eligibleSuccessors` in Leave dialog, move per-member actions into `More` with confirmation on Promote/Demote, step max members cleanly (`2 ↔ 5 ↔ 10 ↔ 15 ↔ 20`) with `48 dp` buttons and plain-language labels, and use distinct icons (`Copy`, `Connection`, `Forward`).
- **Status:** TODO

## 2026-11-12 — Android & Desktop notification robustness, dialog redesign & custom notification center (`NOTIF-01..04`)

Added after implementing Android notification state management, `Verifying` state indeterminate progress, desktop receiving dialog 400 dp dynamic redesign, and desktop unified custom notification center with OS balloon retirement.

### NOTIF-01 — Android transfer 100% verification progress & auto-dismissal
- **Setup:** Android phone paired with a second device; transfer a multi-hundred MB or multi-GB synthetic file while backgrounded and while viewing the Transfers screen.
- **Steps:**
  1. Send a 1 GB file from Peer to Android phone.
  2. Put Flash in the background and pull down the notification shade as download reaches 100%.
  3. Observe the transition between chunk streaming and SHA-256 integrity verification.
  4. Wait for verification to complete; observe notification dismissal behavior.
  5. Repeat another transfer while Flash is foregrounded on the Transfers tab.
- **Pass:**
  - Upon reaching 100% bytes, the ongoing notification transitions to title `"Verifying <file>…"` with subtitle `"Checking file integrity…"` and an active indeterminate progress bar (never sits frozen at raw 100%).
  - When verification completes, the notification transitions to Completed and automatically dismisses after 15 seconds without user intervention.
  - When foregrounded on the Transfers tab, the completed notification is suppressed immediately.
- **Status:** TODO

### NOTIF-02 — Android notification action identity & process restart cleanup
- **Setup:** Assigned Android phone and a paired peer. Preserve app data.
- **Steps:**
  1. Run `TransferNotificationIdentityInstrumentedTest` on the phone. With two concurrent transfers, act on one notification and confirm only the named transfer changes.
  2. Kill the app process during a large transfer, relaunch, and inspect Android's notification shade.
  3. Clear completed transfer history with a separate incoming offer still waiting.
  4. If a test device has legacy notifications from an earlier build, upgrade in place and repeat the relaunch check.
- **Pass:**
  - Colliding IDs retain distinct Android action tokens. Stale and legacy transfer notices disappear on startup, and live notices reflect the current rows.
  - Clearing completed history preserves the pending offer and active transfer notifications.
- **Status:** TODO

### NOTIF-03 — Desktop custom receiving dialog 400 dp fit & action order
- **Setup:** Windows / Linux desktop with display scaling at 100%, 125%, and 150%.
- **Steps:**
  1. Trigger an incoming file offer from a paired peer with a long name (>20 chars) and a multi-GB file.
  2. Inspect the custom toast window card layout, text wrapping, and action buttons.
  3. Trigger an outbound transfer failure.
- **Pass:**
  - Card renders at 400 dp width and expands height dynamically without clipping action buttons at any DPI scaling.
  - File size and transport label are displayed in the metadata row.
  - Action buttons are correctly ordered: **[Decline]** (left, secondary pill) and **[Accept]** (right, accent primary pill) for offers; **[Dismiss]** (left) and **[Retry]** (right) for failures.
  - Buttons have comfortable >= 38 dp pointer targets with visible hover reactions.
- **Status:** TODO

### NOTIF-04 — Desktop unified custom notification center & OS balloon retirement
- **Setup:** Windows / Linux desktop with Flash running minimized / in background.
- **Steps:**
  1. Send a chat message, initiate a voice call, and request pairing from a phone while Flash desktop is minimized.
  2. Observe notification presentation.
  3. Complete a transfer while desktop is focused, then minimize.
- **Pass:**
  - All notifications appear exclusively in our rich custom Compose toast window (zero generic OS balloons / tray messages).
  - Incoming calls show peer name, Voice/Video badge, green Accept and red Decline buttons. Old cards cannot act on a replacement call.
  - Pairing opens the full code-comparison dialog. The toast and diagnostic logs omit the verification code.
  - A different chat can show its alert while Flash is focused. Message bursts do not displace a ringing call. Test keyboard access to desktop toast actions.
  - Completed transfers with an available file show **[Show in Folder]** and **[Open File]**. If a file disappears before the action runs, Flash shows feedback. Completion and chat cards expire after 8 seconds, and failed-transfer cards expire after 15 seconds.
  - Transfers completed while window was focused replay deferred notifications when the window is subsequently minimized.
- **Status:** TODO

### DEV-AUDIT-01 — Nearby mobile header, compact controls and voice accessibility
- **Setup:** Assigned Android phone and Windows desktop. Exercise 320 dp and a typical phone width, 100% and 200% text, with TalkBack and keyboard as applicable.
- **Pass:** Scan network and Connect by IP sit beside Nearby when the full labels fit. At larger text both remain readable and tappable. Scan shows its disabled in-progress state. Long paired-device names remain distinguishable. Performance and Discovery labels stay readable and the selected item is announced.
- **Pass:** The lock, overflow and Retry actions remain individually targetable. TalkBack or keyboard starts a hands-free voice recording and can pause, cancel or send. An interrupted hold stops the capture and releases the mic lease. A permission denial gives feedback and another press checks current access.
- **Status:** TODO for real input and device behavior.

### INVITE-LINK-01 — Verified Android invite links and camera QR opening
- **Setup:** Build with the actual public group and Hub link hostnames and serve the distributed APK signing association on both. Use an assigned phone with Flash installed and a browser profile or device without it.
- **Pass:** Local group and Hub enrollment links and camera QRs open the appropriate confirmation on cold and warm launches. With no app or with a self-hosted Hub that is outside the manifest, the browser can download Flash, copy the original invite, or open the app using the fallback action. An invalid fragment removes open and copy actions, and an expired or used grant is refused on confirmation.
- **2026-11-16 evidence:** Android 14 Infinix X6882B received an in-place APK update. Android verified the live test Hub as an App Link domain and resolved both exact invite paths to Flash as a candidate. The stock browser is also a candidate on this firmware. The custom `flash://enroll` route resolved solely to Flash, and `/admin/` resolved only to the browser. The deployed landing script passed valid and malformed payload checks. Camera and confirmation UI acceptance remain open.
- **Status:** TODO on real hostnames and Android camera.

### INVITE-LINK-02 — Desktop invite protocol association
- **Setup:** The Windows MSI and the EXE's embedded MSI contain the expected registry entries. Build the Linux DEB on a Linux host, then install each platform package in a disposable user environment.
- **Pass:** Browser Open in Flash invokes the packaged app, opens the correct dialog at cold start and while Flash is already running, and leaves it available to paste manually. Uninstall removes the package-owned handler.
- **Status:** TODO for live browser-to-installed-app activation.

### DEV-AUDIT-02 — Cancel during receive verification
- **Setup:** Two assigned devices with a large synthetic file. Interrupt receive verification through a supported control or the sender.
- **Pass:** The receive stays Cancelled, the sender receives no successful completion, no final copy is published, and no stale progress card remains. A read failure with a supplied digest becomes a retryable failure and cleans the partial file.
- **Status:** TODO for the real two-device wire and storage path. The Android-host regression covers cancellation before hash commit and read failure.

### HR6-DEV-01 / ORGT-14 — Secure device replacement on Android + Desktop against live Hub
- **Setup:** Isolated test Hub, Android phone, and Desktop client enrolled in the Hub, plus console operator access.
- **Steps:** Issue a scoped replacement grant for the lost phone binding, redeem on a fresh Android install, verify old binding + active sessions are rejected across Hub restart and LAN revocation sync, and repeat with Desktop replacement.
- **Pass:** Replacement succeeds with explicit department/group selection and quota checks; old/stolen credentials fail across both Hub and LAN; audit log records old -> new binding without secrets.
- **2026-11-16 evidence:** The new Hub package passed on a separate container on `myserver` with disposable data and synthetic device keys. It enforced step-up, returned 409 for a second pending grant, revoked the old REST bearer and proof, and authenticated the replacement. The key behavior persisted after container restart. Physical app and LAN revocation propagation still need the device run.
- **Status:** TODO (automated unit/server tests pass; physical device + isolated live Hub run owed).

### HR7-DEV-01 — Title-only announcement notifications + cold start tap on Android & Desktop
- **Setup:** Physical Android phone (Notification permission granted and denied runs) + Windows Desktop enrolled in isolated Hub.
- **Steps:** Publish announcement via Hub console while target Android app is killed/cold, receive announcement catch-up, inspect notification shade, tap notification, and verify author/mute suppression, and on Desktop use Open Announcement from a toast while the app is foregrounded and while hidden to the tray.
- **Pass:** Title-only notification appears (`ANN-01`/`ANN-10`/`ANN-11`/`HUBT-12` + cold start opens announcement); author suppression and mute silence notifications while feed remains readable; background OS constraints measured and matching docs.
- **Status:** TODO (automated tests pass; physical device cold-start & Android permission/mute verification owed).

### HR8-DEV-01 — Cross-route LAN <-> Hub large-file transfer continuity on physical devices
- **Setup:** Android phone + Desktop sharing a large (>100 MB) file on LAN, toggling Wi-Fi off mid-transfer (forcing Hub resume) and on again in reverse direction.
- **Steps:** Interrupt LAN transfer partway through, allow Hub continuation, repeat starting on Hub and finishing over LAN, verify final output file hash.
- **Pass:** One logical transfer row, one completion row, one published file copy, byte-exact SHA-256 match across LAN -> Hub and Hub -> LAN.
- **Status:** TODO (automated unit/integration tests including normal `sendFile`/`resumeTransfer` `LAN <-> Hub`, `FileContinuityCheckpointStore` restart persistence, and changed-source/oversized refusals pass; physical multi-hundred-MB phone <-> Desktop run owed).

### HR9-DEV-01 — Off-LAN 1:1 and group voice/video calling across two independent networks + TURN relay
- **Setup:** Android phone (cellular / separate AP) and Windows Desktop (home LAN) enrolled in isolated Hub configured with `FLASH_STUN_URLS`, `FLASH_TURN_URLS`, and `FLASH_TURN_SECRET` pointing at a disposable coturn instance (`RELAY_ONLY` and fallback runs).
- **Steps:** Place outgoing and incoming audio and video calls from Android -> Desktop and Desktop -> Android; verify accept, decline, cancel, hang-up, direct candidate attempt, TURN relay fallback, bidirectional media playback, and existing LAN call path.
- **Pass:** Audio and video both flow clearly on direct and relayed paths; late/replayed/revoked signaling is ignored; LAN calls still work with Hub disconnected.
- **Status:** TODO (automated server + client + native `webrtc-java` smoke tests pass; two-network physical device + coturn run owed).

### HR9-DEV-02 — Android background / Doze off-LAN call signaling measurement
- **Setup:** Physical Android phone enrolled in isolated Hub, screen off for 5 minutes and in light Doze while app backgrounded with foreground sync vs standard idle.
- **Steps:** Trigger `FLASH_CALL_SIGNAL` invite from Desktop to Android and record delivery latency / OS socket drop rate.
- **Pass:** Observed background/Doze reachability matches the disclosure in `docs/protocol.md` (and documents whether foreground relay or OS push wake-up is required).
- **Status:** TODO

### HR10-DEV-01 — End-to-end encrypted group messaging on physical Android & Desktop against Hub
- **Setup:** Physical Android phones (A, B, C) and Windows Desktop (D) enrolled in isolated Hub; a linked organisation group created with A, B, C; an older non-`hge1` or un-upgraded peer optional for legacy block check.
- **Steps:**
  1. Send messages across A, B, C, D in the linked group and inspect Hub `mailbox_envelopes` / server logs to verify only `GROUP_SEALED_V1` & `SEALED_V1` ciphertext traverse the Hub.
  2. Remove C from the group; have A send post-removal messages and verify C never displays them.
  3. Add D and rejoin C; verify new messages arrive and neither D nor C receives/decrypts pre-join or gap epochs.
  4. Restart Android & Desktop apps offline, resume online, and verify stored epoch keys reload via Android Keystore / Desktop DPAPI vault and continue encrypting seamlessly.
  5. Open `FlashGroupSettingsSheet` & conversation banner and verify truthful E2EE status (`Group messages are end-to-end encrypted` or fail-closed pause notice when a legacy member is present).
- **Pass:** Plaintext never reaches the Hub database; removed members cannot read post-removal messages; new/rejoined members cannot decrypt pre-join/gap epochs; Keystore/vault survival works across process kill and reboot.
- **Status:** TODO (automated unit/integration/server opacity + mutation tests pass; physical device run owed).

### HR11-ENV-01 — HUBREADY-01..05 live VPS/isolated host deployment + restore rehearsal
- **Setup:** Disposable VPS or isolated container host running the assembled Hub server binary with TLS leaf certificates (`tlsMode=self` or proxy ACME), backup snapshot (`flash-hub.db` + `data.key`), and Chrome Admin Console session.
- **Steps:**
  1. Execute `HUBREADY-01..05` end-to-end through the real TLS proxy and Chrome Admin UI (`https://<host>/admin`).
  2. Rehearse filesystem snapshot backup and restore with matching, missing, and wrong `data.key`, plus offline `keytool delegate` rotation and `keytool revoke` signer revocation with enrolled Android & Desktop clients reconnecting live.
  3. Trigger simulated disk pressure, quarantine alert, and expiring delegation/TLS alerts on the disposable host and verify operator scrape of `/health/detail` and `/metrics` matches `docs/deploy/HUB-SERVER-DEPLOYMENT.md`.
- **Pass:** Live VPS health/metrics/console/restore match automated isolated drills; enrolled Android & Desktop reconnect without data loss on matching restore; missing/wrong key blocks startup.
- **2026-11-16 evidence:** The remote test Hub accepted the saved pre-upgrade state, remained healthy and kept the same public realm ID. Its HTTPS invite routes and association file resolved. The same package in a separate loopback-only container passed management-token health and metrics, first-run console setup, enrollment, announcement synchronization and replacement. The full Chrome console and restore matrix still need dedicated runs.
- **Status:** TODO (automated JVM Ktor `testApplication` & restore drills pass; disposable VPS + Chrome console + real TLS cert run owed).

### HR11-ENV-02 — Production-profile PERF-H03 pilot load benchmark with target fleet & coturn
- **Setup:** Production-sized Hub host + target fleet (or multi-host load generator matching intended tenant concurrency, network RTT, TLS termination, and disposable coturn TURN relay).
- **Steps:** Measure steady-state and burst WebSocket relay throughput, p50/p99 frame latency, SQLite WAL checkpoint size, mailbox drain rate, heap/RSS growth, and TURN relay bandwidth under the documented production deployment profile.
- **Pass:** Meets target pilot capacity without sustained queue backlog, `WAL` stall, or critical alert breach.
- **Status:** TODO (synthetic 50-session / 500-frame JVM host benchmark recorded in `logs/experiments.md`; real multi-host + TLS + coturn pilot soak owed).

## 2026-11-14 — Nearby paired availability, detail actions, Relay/Nearby icons & BottomNav motion (`UXPOL-12..15`)

Added for commits `508dbee6`, `953cdeb6`, `4d53d5dc`, and `26924567`. Host unit, wiring, lint, and debug APK builds pass; physical Android and Desktop visual/interactive checks remain owed.

### UXPOL-12 — Nearby paired-device availability status & offline action gating
- **Setup:** Android phone + Windows/Linux desktop with at least one paired device currently offline (powered off or on a different network) and one paired device discovered nearby / actively connected.
- **Steps:**
  1. Open `Nearby` and inspect the paired-devices list (`TrustedTile`) for both the offline peer and the nearby/connected peer.
  2. Open `FlashNearbyDetailPane` (two-pane detail on wide/desktop or detail sheet/pane on phone) for the offline paired peer, then for the discovered/connected peer.
  3. On the offline peer's details, inspect `Voice Call`, `Video Call`, `Open Chat`, and `Send File`, and tap `Open Chat` and `Send File`.
- **Pass:**
  - Offline paired peer shows `Offline` in the Nearby row and `Offline · Not nearby` (offline status dot, `Not connected` connection label) in Device details; `Voice Call` and `Video Call` are visibly disabled while `Open Chat` and queued `Send File` remain enabled and actionable.
  - Discovered/connected peer shows `Nearby` / `Online` in the Nearby row and `Available nearby` / `Online` (green dot) in Device details with `Voice Call` and `Video Call` enabled.
- **Status:** TODO

### UXPOL-13 — Compact non-scrolling single-line quick actions in `FlashNearbyDetailPane`
- **Setup:** Android phone at narrow phone width (`<= 360 dp`, e.g. `320 dp` and `360 dp`) and Desktop narrow pane, tested at `1.0x` normal font scale and `>= 1.3x` / `200%` large font scale.
- **Steps:**
  1. Open Device details (`FlashNearbyDetailPane`) for a paired peer on narrow phone and Desktop widths at `1.0x` font scale.
  2. Repeat at `>= 1.3x` / `200%` large font scale (and `< 290 dp` effective content width if available).
- **Pass:**
  - Primary (`Open Chat`) and quick actions (`Voice Call`, `Video Call`, `Send File`) sit directly beneath the compact hero card above the fold without requiring scrolling.
  - All action labels render cleanly on a single line without awkward mid-word wrapping or clipping; at `< 290 dp` or `>= 1.3x` font scale, quick-action tiles stack cleanly into full-width single-line buttons.
- **Status:** TODO

### UXPOL-14 — Redesigned `FlashIcons.Relay` (Hub Relay Bridge) & `FlashIcons.Nearby` (Discovery Compass) visual clarity
- **Setup:** Android phone and Desktop app in Light and Dark themes (enrolled in Hub so Hub/Relay badges and Nearby tab are both visible).
- **Steps:**
  1. Inspect `FlashIcons.Nearby` on the bottom navigation bar, Medium/Expanded navigation rail, and Nearby headers alongside Wi-Fi / Wi-Fi Direct transport icons.
  2. Inspect `FlashIcons.Relay` wherever Hub Relay transport/status appears alongside `FlashIcons.Wifi`, `FlashIcons.WifiDirect`, and `FlashIcons.Hub`.
- **Pass:**
  - `FlashIcons.Nearby` reads unmistakably as a Discovery Compass (outer ring + tilted 4-point diamond needle) with zero resemblance to Wi-Fi arcs.
  - `FlashIcons.Relay` reads unmistakably as a Hub Relay Bridge (top server node with status dot + symmetric arms to two peer endpoints) and is visually distinct from `Wifi`, `WifiDirect`, and `Hub` in both Light and Dark modes at standard icon sizes.
- **Status:** TODO

### UXPOL-15 — Bottom navigation per-tab click & reselect animations + `reduceMotion` collapse
- **Setup:** Android phone with OS animations enabled, and separately with system Reduced Motion enabled (`FlashTheme.motion.reduceMotion = true`) and an RTL locale (`ar`/`he` or forced RTL layout direction).
- **Steps:**
  1. Tap across all 5 bottom navigation destinations (`Chats`, `Transfers`, `Hub`, `Nearby`, `Settings`) and tap the already-active tab again (re-select), including rapid repeated taps on `Settings`.
  2. Enable system Reduced Motion and repeat tab switches and re-selects.
  3. Switch to RTL layout direction and tap `Chats`, `Transfers`, and `Nearby`.
- **Pass:**
  - Each tab plays its distinct click/re-select motion without disturbing the pill indicator slide/squash-stretch or `PulseRing`: `Settings` rotates `+90°` cumulatively per click (preserving in-flight angle on rapid taps and resting angle on deselect); `Chats` bounces + tilts; `Transfers` executes opposing send/receive nudges; `Hub` elevates upright; `Nearby` performs a sonar micro-tilt ping.
  - Under RTL, lateral nudges/tilts (`Chats`, `Transfers`, `Nearby`) mirror naturally.
  - With `reduceMotion` enabled, all icon transforms and gear rotation collapse cleanly to identity with no jarring jump or residual offset.
- **Status:** TODO

### UXPOL-16 — Compact Transfers rows and conversation header

- **Setup:** Android phone and desktop with narrow and wide panes, long file and peer names, and an encrypted direct chat.
- **Steps:** Inspect Transfers with an incoming offer, an active transfer, a long failure reason and a completed receive. Repeat with large text and in dark mode. Open the chat in online and offline states. Tap Retry when offline and open encryption details by touch and with assistive input. Check a received text and voice note in both the normal and Ultra Low bubbles. Open message options and start and pause the voice note.
- **Pass:** File name, peer and status each take one line in the list, row actions are reachable, and the detail view shows full file names and failure reasons. The username sits directly above presence. The lock opens its trust sheet and the compact Retry pill starts a reconnect. Timestamps sit close to text and voice content, and the options and playback controls remain usable.
- **Source:** [Transfers refinement](../ui/transfers-nearby-refinement.md), [UI-004](../ui/chat-screen.md#ui-004--chat-header).
- **Status:** TODO

### UXPOL-17 — One recipient bubble per image or voice transfer

- **Setup:** Two paired physical devices with a shared LAN and a chat. Use two distinct photos, including two with the same display name if available.
- **Steps:** Send one photo and one voice note. Interrupt and reconnect the LAN during a second send and retry if needed. Select the same photo again in one draft, then press Send quickly twice. Repeat with two distinct photos in a draft, then send the original in a fresh draft. Repeat with a Hub-routed direct chat if available.
- **Pass:** One receiver bubble and one saved file per photo or voice note, including after retry. Repeat selection in one draft creates one tray item and one sender transfer ID. Distinct photos are delivered once each, and the fresh draft creates one new transfer. If a duplicate appears, capture both logs and the corresponding transfer IDs and routes.
- **Source:** ERROR-1024/1025 and [UI-012](../ui/attachment-button.md).
- **Status:** TODO

### UXPOL-18 — Cross-screen visual polish across Android & Desktop (Passes 1–4)

- **Setup:** Physical Android phone(s) (light and dark themes, standard and large font scaling, narrow `<=360 dp` and foldable/tablet widths if available, plus home screen widget added) and Desktop app (custom UI scale e.g. `1.25x` and default `1.0x`, narrow short window height, light and dark themes).
- **Steps:**
  1. Check left navigation rail badges, desktop sidebar scroll in a short window with multiple tabs/badges, chat list dividers, archived chats badge, search bar/sheet clear targets, swipe + right-click row actions, and loading skeletons.
  2. In a conversation, verify group typing status spacing, selection toolbar `48 dp` buttons and divider, full-screen media viewer long caption scrolling, attachment reply fallback labels (`Voice message`, `Photo`, file name), outgoing/incoming quoted reply legibility, `36 dp` reaction menu buttons, centered desktop sheet drag handle, and scrolling on Peer Details / Encryption / Fingerprint sheets.
  3. Check Hub filter chips and department chevrons, Radio permission banner wrapping at narrow widths, Settings row chevrons, red destructive `"Disconnect from Organization"` row, scrollable approvals dialog, and full-width display name dialog field.
  4. Exercise 1:1 & group audio/video calls (light & dark themes), active video PiP (including group calls), group strip badges, ended-call Close button label, Desktop `Flash` transfer toast window at non-`1.0x` UI scale, themed desktop snackbar, `48 dp` `DesktopPttButton`, and the Android home screen widget.
- **Pass:** No clipped badges, overlapping labels, or truncated action pills; clear buttons, attachment triggers, voice bar, selection toolbar icons, and `DesktopPttButton` respond reliably to touch/mouse clicks; long captions/sheets/dialogs scroll smoothly; light-mode camera-off video call overlays remain readable on the dark placeholder backdrop; desktop toasts scale cleanly and the Android widget matches Flash `graphite`/`pulse` colors.
- **Source:** Passes 1–4 visual polish remediation (`logs/progress.md`, `2026-11-14`).
- **Status:** TODO

### UXPOL-19 — Desktop tray icon and voice recording button

- **Setup:** Windows desktop with the system tray available and an Android phone. Open a conversation with an empty composer. Repeat with reduced motion enabled.
- **Steps:** Check the tray icon, then tap or click different parts of the mic button. On Android, verify a short tap shows the hold hint and a long press starts recording. On desktop, click to start and stop recording. Repeat after sending text so the composer switches back to the mic.
- **Pass:** The desktop tray shows the Flash app icon. The mic responds across its target, the hint leaves the composer visible, and the press animation is suppressed with reduced motion.
- **Source:** Desktop tray and voice message button fixes in `logs/progress.md`.
- **Status:** TODO

### DESK-RESUME-01 — Restore desktop LAN transfers after restart

- **Setup:** Paired Windows or Linux desktop and physical Android device on the same LAN with a large local file. Disable Hub file routing for this check.
- **Steps:** Quit or terminate Flash on desktop partway through receiving, reopen and retry. Repeat with desktop sending, then with both peers restarted. Check a changed send source, a deleted receive partial, a dismissed row and an SDK host with `enableResume = false`.
- **Pass:** Interrupted work returns with Retry, and paused rows retain their state without automatic sends. Verified receiver progress is reused, the completed file hash matches and a changed source is refused. A missing partial is rebuilt from bytes received after retry. Dismissed rows stay gone, and the SDK opt-out skips restoration.
- **Source:** ADR-362 and `FlashDesktopEngineTest`.
- **Status:** TODO

### MEDIA-PLAY-01 — Same Android viewer from poster to playback

- **Setup:** Android phone with a mixed photo/video album and local H.264/AAC clips. Include landscape and portrait clips, a long caption and a corrupt video. Repeat with large text, reduced motion and Minimal visual quality.
- **Steps:** Open a video from chat and from Shared Content. Play, pause, scrub and replay. Swipe to a photo during playback, rotate the phone, reopen the clip, background the app, then return. From a corrupt clip, use the system-player action. Try TalkBack and Android Back.
- **Pass:** Poster stays visible until a frame renders. Close, album navigation and file actions remain in the same viewer. Playback remains correctly fitted, scrubbing does not change album page, and paging, closing or backgrounding stops audio. Back returns to the prior surface. Loading and error states remain readable, and controls are reachable at large text sizes.
- **Source:** UI-018 and ADR-363.
- **Status:** TODO

### MEDIA-PLAY-02 — Check Android video surface and glass on supported device tiers

- **Setup:** An API 24–30 phone, an API 31+ phone and a tablet or foldable if available. Use bright and dark clips and the local picker and received-file URI paths.
- **Steps:** Compare letterboxing and glass contrast in portrait and landscape. Seek while playing a long clip and switch between videos several times. Inspect playback logs, frame drops and repeated audio output.
- **Pass:** The graphically lighter fallback remains legible on older or constrained hardware. Chrome draws over the decoded video throughout, player resources release on page changes, and the playlist stays responsive.
- **Source:** UI-018 and the Media3 surface note in `docs/android-platform-notes.md`.
- **Status:** TODO

### MEDIA-PLAY-03 — Windows inline video in the installed app

- **Setup:** Windows installer built from ADR-364. Open a local H.264/AAC MP4 from a chat video tile and a downloaded file attachment. Include a Unicode path, a corrupt file and a second Windows GPU or architecture when available.
- **Steps:** Open the poster, play, pause and seek, seek near the end and replay, page away and close. Try dragging the timeline and using the arrow keys. Check narrow and landscape windows at 100% and 200% text. Try the system-player action on the corrupt file. Watch audio and memory across repeated opens and closes.
- **Pass:** Video and audio play inline. Controls draw above video and remain readable. Seek and replay land where expected, closing releases playback, and unsupported media offers the system player. Record installed DLL and package size, GPU and codec details, and any frame drops.
- **Source:** UI-018 and ADR-364.
- **Status:** TODO

### MEDIA-PLAY-04 — Android double-tap seek and revised timeline

- **Setup:** Android phone, a clip longer than 30 seconds, and an adjacent photo in the album.
- **Steps:** Double-tap the right half during playback and while paused. Repeat quickly and near the end. Drag the timeline, toggle chrome with one tap, page to the photo and double-tap to zoom. Repeat in landscape and with large text. Use TalkBack to read and adjust playback position.
- **Pass:** Each video gesture advances by up to ten seconds, briefly shows the jump and preserves pause. The timeline clamps at the end, responds to drag and accessibility actions, and keeps both time labels readable. Photo zoom and album paging still work.
- **Source:** UI-018.
- **Status:** TODO

## 2026-11-18 — Module IF review follow-up

### IFREV-01 — Required group encryption at the Hub boundary

- **Setup:** An isolated test Hub and two enrolled test clients. Include the supported encrypted group workflow and a compatibility fixture for a readable group message.
- **Steps:** Set group encryption to required and verify the relay contract with a recipient online and offline. Check server delivery, mailbox outcome and the sender response.
- **Pass:** Readable group traffic is refused before forwarding or queuing, with a policy result. Encrypted group traffic still reaches members.
- **Source:** ERROR-1031 and IF-01.
- **Status:** TODO

### IFREV-02 — Live group policy change and delayed refresh

- **Setup:** An isolated Hub in inspectable mode and enrolled signed Android and installed Windows clients from the same current `dist/2.3.2` checksum manifest.
- **Steps:** Cold-launch both clients and observe the Hub connection through one 60-second policy refresh interval. Change to required while both clients are open. Delay the next policy response and exercise a reconnect and enrollment change against the test setup.
- **Pass:** Both clients start and remain open through the refresh. Connected clients converge on current policy. Delayed responses cannot restore a superseded or wrong-enrollment policy. A refresh failure preserves confidentiality and shows an accurate state.
- **Source:** ERROR-1032, ERROR-1047, ERROR-1048 and IF-02. The 2026-11-23 Android debug smoke passed startup with an existing enrollment. The signed V760 build passed cold launch after the in-place update.
- **Status:** TODO

### IFREV-03 — Partly successful member addition

- **Setup:** An enrolled creator with two selected Hub members. Remove one member from the test directory before sending the create request.
- **Steps:** Submit the initial roster. Compare the creator's view with the Hub, then submit a valid roster and check both hosts.
- **Pass:** The invalid roster returns an error and creates no Hub group or local conversation. The valid request creates one group with the full roster and both hosts converge.
- **Source:** ERROR-1033 and IF-05.
- **Status:** TODO

### IFREV-04 — Repeated Create while the Hub is slow

- **Setup:** An enrolled group creator on Android or Windows and an isolated Hub fixture with a delayed create response.
- **Steps:** Tap Create repeatedly while submitting one group. Repeat with Retry after a simulated lost response.
- **Pass:** The action indicates an in-flight request and the directory contains exactly one group for that creation intent. A separate later creation remains possible.
- **Source:** ERROR-1034 and IF-06.
- **Status:** TODO

### IFREV-05 — Live Hub directory group regression

- **Setup:** Android and Windows clients and a test Hub built from matching source containing 070cd00a and c1afba21 or later.
- **Steps:** Create a directory group on each host, observe cross-client roster update without manually refreshing, join through open and approval-based routes, and remove a previously preauthorized member. Verify roster version after auto-join enrollment and reject an unknown admin ID.
- **Pass:** Host group list, header and member states agree. Join and removal produce the current signed roster on each connected client. Pending approval remains visible until decided, and a removed preauthorized device needs authorization under the current group rules.
- **Source:** C1–C4 and S1–S3 in the [module audit](../audit/2026-11-17-module-if-review.md#earlier-hub-groups-audit-against-current-source).
- **Status:** TODO

### IFREV-06 — Hub directory invite browser and app handoff

- **Setup:** A matching test Hub, Android build and installed Windows build. Have one listed Open group, one listed Request approval group, a different Hub enrollment and a device without enrollment.
- **Steps:** Share the group link from a manager device and open it from a browser and from chat. Confirm on the enrolled device. Exercise the wrong enrollment and an expired link. Check a current link after a routine roster change, then change group visibility or join mode and try it again.
- **Pass:** The landing page exposes Open in Flash. Flash opens confirmation and follows current group visibility, scope and approval policy. A routine roster change preserves a current link. Wrong-Hub, expired and policy-invalidated tokens cannot resolve. Local peer invites still open and join through the peer flow.
- **Source:** IF-03 and ADR-365–367. Android and Windows association checks are INVITE-LINK-01/02.
- **Status:** TODO

### HUBWORK-06 — Hub entry, refresh, and retry on Android and Windows

- **Setup:** One enrolled device with no directory snapshot and one with a saved snapshot. Use a test Hub with a slow directory response and working Groups and News endpoints.
- **Steps:** Open the Hub cold, switch sections, leave while refreshing, and reopen. Refresh from the header and by pulling down on Android. Test offline and recovery, then repeat with reduced motion and large text.
- **Pass:** Cold entry shows one clear loading state. Saved content and list position survive a refresh. Groups and news can appear before the directory completes, reopening joins the existing refresh, and a retry starts without waiting for the automatic cooldown. Capture the `hub.ui.refresh` duration and directory time from the device log.
- **Source:** The [Hub workspace refresh refinement](../ui/hub-workspace-redesign.md#2026-11-18-refresh-refinement).
- **Status:** TODO

### HUBWORK-07 — Windows Hub beside the active conversation

- **Setup:** An enrolled Windows build, one existing chat, and one person or group available in Hub.
- **Steps:** Type an unsent draft in the existing chat, scroll its messages, and choose Hub from the rail. Open a person and a group from Hub. Return to Chats, then repeat with a narrow window and use Back after opening a chat from Hub.
- **Pass:** In the split layout, the active chat, draft, message position and divider stay in place when Hub opens. Hub stays selected when a chat opens from it. In a narrow window Back returns to Hub. Resizing never shows the wrong chat or silently loses the draft.
- **Source:** The [desktop conversation pane refinement](../ui/hub-workspace-redesign.md#desktop-conversation-pane).
- **Status:** TODO

## 2026-11-24 — Release documentation and API parity follow-up

### REL23-LINUX-01 — Install and launch the published Linux 2.3.2 packages

- **Setup:** An x86-64 Linux desktop, the two Linux files from the Flash `v2.3.2` app release,
  and `SHA256SUMS-linux.txt`. Use a spare user or backed-up Flash state for the upgrade check.
- **Steps:** Verify the downloads. Install the DEB on Debian or Ubuntu and launch from the app menu.
  Launch the portable archive from a user-owned directory. Repeat the upgrade on an existing install.
- **Pass:** Both packages launch and report 2.3.2. A DEB upgrade preserves the existing identity,
  chats and transfer history. The portable launcher uses its bundled Java runtime.
- **Status:** TODO. Package metadata, launchers, payloads and GitHub SHA-256 digests passed inspection.

### REL23-01 — SDK beta resolves from the public JitPack tag

- **Setup:** Isolated Android and JVM consumers using JDK 17 and a fresh cache for Flash modules.
- **Steps:** After `v2.3.0-beta.1` is tagged, resolve `com.github.Soko-Aerial.Flash` from JitPack
  with Google and Maven Central. Compile using the umbrella engine, calling UI and a messaging
  API that returns an enterprise type. Confirm JitPack built the intended commit.
- **Pass:** The Android and JVM variants resolve, and both consumers compile against the published artifacts.
- **Status:** TODO. The public tag and JitPack build were absent as of 2026-11-24.

### REL23-02 — Hub join-link authorisation and use counts

- **Setup:** An isolated Hub with a scoped console administrator, an enrolled group manager, and two groups in different scopes.
- **Steps:** After the server fix, verify link issuance, permitted resolution and authorised link revocation on both API surfaces. Verify that denied resolution and revocation preserve the other group's link and its remaining uses.
- **Pass:** Revocation applies to a link in the authorised group. Only authorised resolutions consume uses. The normal join and approval flows still work.
- **Source:** ERROR-1054.
- **Status:** TODO (server fix and host regressions passed 2026-11-26 across 77 suites / 729 `:server:test` cases; live isolated-Hub verification owed before publishing the Hub beta).

## 2026-11-26 — Group Relayed stickiness, invite IF fixes, and Desktop invite handoff

### GRP-RELAY-01 — Group recovers from Relayed to LAN on local network

- **Setup:** Two or more Hub-enrolled devices in a shared group on the same LAN (including ECO mode and after idle/sleep).
- **Steps:** Open the group chat while no LAN WebSocket is yet open, send a message and a file/media attachment, and observe the transport badge and delivery path. Disconnect Hub momentarily and confirm stale Hub presence clears after two failed polls.
- **Pass:** Group dials LAN on demand (not stuck on `Relayed`), uses LAN/swarm for files when peers are local, and reflects LAN availability accurately without stale `Relayed` state.
- **Source:** Commits `e1483934`, `37b6ea70`, `c2952dbd`.
- **Status:** TODO.

### GRP-INV-01 — Local group invite joins without hanging on "Waiting for a member"

- **Setup:** Two or three local devices on the same LAN (including ECO mode, unpaired invitee, and non-admin forwarder + admin topology).
- **Steps:** Create a fresh group, share a local `flash://g/1/...` invite (including from a non-admin member), accept on a local invitee, test app restart while pending, test cancelling a pending join, and test approval/refusal via a non-admin forwarder when the admin is not directly connected to the invitee.
- **Pass:** Hint dialing and discovery complete without premature `Waiting for a member` hang; pending status and Cancel work cleanly in the dialog; restart preserves group name and hints; forwarded approval/refusal completes cleanly.
- **Source:** Commits `e1483934`, `37b6ea70`, `6597cda3`, `c2952dbd`.
- **Status:** TODO.

### GRP-INV-02 — Hub group invite `maxUses`, wrong-Hub origin, and pending-row cleanup

- **Setup:** Updated test Hub (`9eadbe2e` + `c2952dbd`) and two enrolled clients (plus a link pointing to a different Hub origin and a `maxUses = 1` link).
- **Steps:** Resolve a `maxUses = 1` link twice from the same device, once from an already-member, and once from a second distinct device. Open an `https://<other-hub>/invite/group#...` link from an enrolled client (Android and Desktop). Request to join a `REQUEST_APPROVAL` group and approve from the console while the requester is online.
- **Pass:** Same-device retry and already-member resolve succeed without consuming extra uses while the 2nd distinct device gets `404`; wrong-Hub HTTPS link shows a Hub-mismatch message (not generic `404`); pending approval row disappears immediately on `DIR_SYNC` without waiting 60 s.
- **Source:** Commits `9eadbe2e`, `37b6ea70`, `6597cda3`, `c2952dbd`.
- **Status:** TODO.

### DESK-INV-01 — Opening an invite with Flash on Windows/Linux Desktop

- **Setup:** Installed Desktop build (already running and minimized/backgrounded, plus cold start) and an already-enrolled Desktop profile.
- **Steps:** Click **Open in Flash** from browser landing pages for `flash://g/1/...`, `flash://g/2/...`, `flash://enroll/?...`, and `https://<host>/invite/group#...` (both quoted and `--open-invite=...` forms), plus an invalid `--open-invite` URL.
- **Pass:** Flash comes to the foreground AND opens `FlashJoinGroupDialog` or root `FlashEnrollDialog` (not auto-closed when already enrolled); invalid `--open-invite` shows a clear snackbar error instead of silently focusing the window.
- **Source:** Commits `6597cda3`, `c2952dbd`.
- **Status:** TODO.

## 2026-11-29 — Telegram Architecture Audit P0 Quick Wins

### P0-PROF-01 — Generate & ship Baseline Profile and measure A/B Macrobenchmark

- **Setup:** Physical Android device (API 29+, unlocked, screen on) or rooted/userdebug emulator connected via `adb`.
- **Steps:**
  1. Generate unobfuscated Baseline + Startup profiles: `tools\flash-gradle.cmd :benchmark:connectedBenchmarkAndroidTest -PflashBenchmarkMinify=false -Pandroid.testInstrumentationRunnerArguments.class=com.transfer.flash.benchmark.BaselineProfileGenerator`.
  2. Copy generated `baseline-prof.txt` / `startup-prof.txt` into `app/src/main/` and rebuild `:app:assembleBenchmark`.
  3. Run A/B Macrobenchmark (`CompilationMode.None` vs `CompilationMode.Partial(Require)`): `tools\flash-gradle.cmd :benchmark:connectedBenchmarkAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.transfer.flash.benchmark.StartupBenchmark` (optionally passing `-Pandroid.testInstrumentationRunnerArguments.flash.benchmark.conversationTitle=<title>` on a seeded chat).
- **Pass:** `BaselineProfileGenerator` completes without skipping tabs, `app/src/main/baseline-prof.txt` is packaged into the release/benchmark APK (`assets/dexopt/baseline.prof`), and `StartupBenchmark` shows measurable cold-start and tab-scroll latency improvement over `CompilationMode.None`.
- **Source:** [2026-11-23 Telegram full architecture review](../audit/2026-11-23-telegram-full-architecture-review.md) P0 #2, [2026-11-22 UI performance review](../audit/2026-11-22-telegram-flash-ui-performance-review.md) OP-05.
- **Status:** TODO.

### P0-ICON-01 — Android App Icon switching, static shortcuts, shares, and deep links

- **Setup:** Physical Android device (API 26+ adaptive icons and, if available, API 24–25 fallback) upgrading over an existing Flash install or clean install.
- **Steps:** Open **Settings → Appearance & Feedback → App Icon**, switch through `Midnight`, `Signal`, `Amber`, `Mono`, and back to `Default` (testing Reset to defaults as well). After switching away from `Default`, verify: (a) home-screen / launcher icon updates without force-killing Flash, (b) long-pressing the icon still shows static app shortcuts, (c) sharing a file into Flash (`ACTION_SEND`) and opening a `flash://` / HTTPS invite link still launch `MainActivity`, and (d) tapping a chat/transfer notification opens the right screen. Also confirm the App Icon picker is hidden on Desktop.
- **Pass:** Only one Flash launcher icon is ever shown in the drawer, icon changes cleanly with `DONT_KILL_APP`, and shortcuts, share targets, deep links, widgets, and notifications remain intact.
- **Source:** [2026-11-23 Telegram full architecture review](../audit/2026-11-23-telegram-full-architecture-review.md) P0 #5.
- **Status:** TODO.

### P0-STAB-01 — Compose stability config live-UI staleness & WS throughput sanity check

- **Setup:** Physical Android phone + Desktop host on the same LAN running the build with `ui/chat/compose_compiler_config.conf` wired and `WsTransferClient`/`WsTransferServer` `tcpNoDelay = true` + 1 MiB socket buffers.
- **Steps:** Exercise rapid message sends, reactions, delivery receipt transitions, attachment progress ticks, typing indicators, transfer cancellations, and small-file/large-file LAN transfers across Chats, Hub, Nearby, and Transfers.
- **Pass:** Zero stale UI rows or missed recompositions (confirming `kotlin.collections.*` and `core.{messaging,transfer}.model.*` stability promises hold under live mutations), and no latency/stall regressions on small WebSocket control/ACK frames.
- **Source:** [2026-11-23 Telegram full architecture review](../audit/2026-11-23-telegram-full-architecture-review.md) P0 #1 & P0 #3.
- **Status:** TODO.

## 2026-11-29 — P1 Wave 1 UI & Chat Speed

### P1-PAGE-01 — Chat history pagination past 100 messages & simultaneous prepend/arrival anchor stability

- **Setup:** Physical Android phone + Desktop host with a conversation containing 250+ local messages (mixed text, attachments, and reactions).
- **Steps:**
  1. Open the conversation (verify initial window loads the newest 100 messages) and scroll upward toward the oldest loaded edge on both Android and Desktop.
  2. While scrolled up mid-history (and while a older-history page is being prepended), send/receive new live messages from the peer and toggle a reaction/draft/transfer progress update.
  3. Open a global search hit targeting a message older than 100 messages and switch rapidly between two conversations.
- **Pass:** Older history pages prepend smoothly past 100 messages without duplicate requests or jumping the `(messageId, pixelOffset)` reading position; live arrivals increment the unseen badge without snapping the viewport away from history; chat switching cancels in-flight paging cleanly.
- **Source:** Commits `615d5875`, `2af23b84`; [2026-11-23 Telegram full architecture review](../audit/2026-11-23-telegram-full-architecture-review.md) §2/#5 & P1 #7; [2026-11-22 UI performance review](../audit/2026-11-22-telegram-flash-ui-performance-review.md) OP-01, CH-05..CH-12, DT-05, DT-06.
- **Status:** TODO.

### P1-NAV-01 — Android retained root tabs, `MEDIUM` tier GPU transitions, and predictive back

- **Setup:** Android phone running `MEDIUM` performance mode (or forced via Settings) and Android 14+ device with predictive back gesture enabled.
- **Steps:**
  1. Scroll through Chats, Nearby, Transfers, and Hub, switching tabs repeatedly and returning to previously scrolled positions.
  2. Open a conversation, begin a slow edge-swipe back gesture halfway, release to cancel, and then complete a full back gesture; also test switching between `LOW`, `MEDIUM`, and `HIGH` motion tiers.
- **Pass:** Tab scroll positions and state remain warm across switches without frame spikes; `MEDIUM` tier plays smooth GPU-composited transitions; cancelling predictive back clears preview state cleanly without stuck overlay or visual snap; Nearby 4 s polling stops when leaving the Nearby tab.
- **Source:** Commits `5ecb77dd`, `3fb4d707`, `cf93913b`; [2026-11-23 Telegram full architecture review](../audit/2026-11-23-telegram-full-architecture-review.md) §2/#1/#4/#7 & P1 #6/#7; [2026-11-22 UI performance review](../audit/2026-11-22-telegram-flash-ui-performance-review.md) BT-02, BT-12, CH-16, CH-19, OP-11, OP-13.
- **Status:** TODO.

### P1-DESK-01 — Desktop retained tabs, split-pane resize, and Linux/macOS OS reduce-motion

- **Setup:** Desktop app on Windows, Linux (GNOME/KDE/XFCE), and macOS.
- **Steps:**
  1. Scroll Chats, Hub, Nearby, and Transfers, switch tabs, and resize the window across the single-pane ↔ two-pane split threshold while a conversation is open and live transfers/calls are active.
  2. Toggle the OS reduce-motion / animations setting on Linux (`gsettings` / KDE / XFCE / `FLASH_REDUCE_MOTION`) and macOS (`com.apple.universalaccess reduceMotion`) and observe transitions.
- **Pass:** Tab states stay warm without root-level recomposition stutters during live transfers or discovery; split-pane resize preserves conversation state cleanly without duplicate instances; OS reduce-motion preference is honored immediately on launch/setting change.
- **Source:** Commit `5ce221db`; [2026-11-23 Telegram full architecture review](../audit/2026-11-23-telegram-full-architecture-review.md) §2/#1/#4/#7 & P1 #6/#7.
- **Status:** TODO.

### P1-UI-01 — Trimmed bubble press/long-press, voice playback ticks, and thumb-first `FlashMediaViewer`

- **Setup:** Physical Android device + Desktop host with chats containing text, replies, voice notes, and large high-res photos.
- **Steps:**
  1. Fling rapidly through a dense conversation, tap/long-press bubbles to open the focus overlay, and swipe to reply.
  2. Play a voice note and observe the scrubber/duration ticks while scrolling the list.
  3. Open a large photo in `FlashMediaViewer`, pinch-zoom/pan, swipe between album photos, and dismiss vertically; inspect Nearby, Transfers, Hub, and Settings mode picker at compact (320 dp) and tablet/desktop widths.
- **Pass:** Bubble press/long-press/swipe remain responsive with zero layout jank; voice playback ticks update smoothly without recomposing sibling rows; `FlashMediaViewer` shows the cached thumbnail immediately while the full bitmap decodes in the background; `FlashHubScreen` opens directly in two-pane on wide screens without a frame-1 single-pane flash and `SettingsModeOptions` never clips or throws under tight bounds.
- **Source:** Commits `b24748ff`, `762f9eb0`; [2026-11-22 UI performance review](../audit/2026-11-22-telegram-flash-ui-performance-review.md).
- **Status:** TODO.

### P1W2-STREAM-01 — Play an Android video receive before `Downloaded`

- **Setup:** Two Android phones on the same LAN, one sending a 40–80 MB MP4 (one faststart/`moov`-first file and one camera-style `moov`-last file), the other receiving it. Log `adb logcat -s FLASH_VIDEO TRANSFER`.
- **Steps:**
  1. Start the send and, while the receiving card still says Downloading, tap the video card.
  2. Let it play for ~5 s, scrub to a position inside the verified prefix, then scrub towards the end where nothing has arrived yet.
  3. Repeat with the `moov`-last file, and once more after pausing the receive (Pause, then tap the card).
  4. While it plays, let the receive finish and confirm the same player keeps playing (the file is moved into place mid-playback).
  5. Cancel a different receive mid-flight and tap its card.
- **Pass:** A `moov`-first MP4 starts playing before the row reaches Downloaded, stalls/retries rather than erroring while bytes are still arriving, and reaches the end normally; the `moov`-last file shows the playback error banner with "Open in system player" instead of a black screen (Download-Only fallback), and tapping the card never opens a zero-filled partial through the system viewer; playback survives the completion move without restarting; a cancelled or failed receive's card offers no play action; no `IllegalStateException`/`OutOfMemoryError` in logcat and the file descriptor count does not grow per tap.
- **Source:** Task 4 (`feature/telegram-audit-p1w2-p2`), `RealFlashTransferRepository.receiveAvailability`, `FlashProgressiveReader`/`Mp4BoxIndex`, `FlashProgressiveDataSource` + `FlashVideoSurface.android.kt`, `AndroidProgressiveMedia`.
- **Status:** TODO.

### P1W2-STREAM-02 - Progressive viewer safety: no zeros, cancellation, seek recovery and rotation

- **Setup:** Two Android phones on one LAN; one sends a 40–80 MB faststart MP4 and one 20 MB WebM, plus one camera-style `moov`-last MP4. On the receiver run `adb logcat -s FLASH_VIDEO TRANSFER`, and watch `adb shell ls -l /proc/<pid>/fd | wc -l`.
- **Steps:**
  1. While the faststart MP4 is still Downloading, tap its card and immediately confirm the viewer opens only after the probe (a brief pause) and starts playing; tap the WebM card and confirm the viewer does **not** open and a "Video is still downloading" message appears.
  2. While it plays, open the action dock: confirm Save, Share and Forward are absent; force a playback error (scrub to the very end) and confirm the scrubber and play control stay visible, no "Open in system player" is offered, and dragging back resumes.
  3. Cancel the receive while the viewer is open: confirm the player stops with "The transfer stopped before this part arrived" rather than playing to a silent end or looping retries.
  4. Let a different faststart receive complete while its viewer is open, rotate the phone, and confirm the restored viewer plays the published final file (not a black screen or an error).
  5. Repeat taps 10 times on one in-progress card and compare the fd count before and after; close the viewer and confirm it returns to the baseline.
- **Pass:** A non-streamable in-progress file never opens any player (no zeros, no external viewer); Save/Share/Forward and the external opener are absent while streaming; a cancelled/failed/dismissed transfer aborts with the terminal message within a second; a seek past the frontier recovers by seeking back, not by tearing down the controls; rotation after completion finds the final file; the fd count does not grow per tap or per viewer close.
- **Source:** F4 remediation, ADR-371 amendment, ERROR-1060.
- **Status:** TODO.



## 2026-11-30 - P1 Wave 2 and P2 chat/call polish

### P1W2-SEEK-01 - Resume a paused large send without reading the confirmed prefix
- **Setup:** Android + Desktop, a 1-2 GB file, `adb logcat -s TRANSFER` (or the desktop log).
- **Steps:** Start a send, pause mid-file, resume, and resume again after a restart. On Android repeat with a `content://` file from Files/Downloads and with a cloud/proxy provider if available.
- **Pass:** The resumed send opens at the first missing chunk (desktop: the file position jumps; Android: no visible full-prefix read delay), chunk hashes and the final whole-file hash still match, a provider that cannot seek falls back to the linear skip and still completes, and the source-identity guard still refuses a changed file.
- **Source:** Commit `629cd167`, ADR-368, `FileSourceOpener.openAt` / `ChunkStream.skipTo`.
- **Status:** TODO.

### P1W2-SEEK-02 — Resume around a partial final chunk and confirm descriptor cleanup

- **Setup.** An Android phone and a Desktop peer, a source whose length is a few bytes past a chunk boundary, and transfer logs on both hosts. On Android use Files and a provider that serves a stream if available.
- **Steps.** Interrupt and resume a transfer near its last chunk in both directions. Repeat after the receiver has stored the final chunk but the sender has not observed completion, and again with several disjoint runs of confirmed chunks. Repeat a failed linear-skip attempt with a provider whose stream ends before the saved offset. Compare the sender's open descriptor count before and after repeated failures.
- **Pass.** A fully confirmed file completes without an EOF error or repeated payload. A resume sends the missing chunks, produces the original digest, and accounts for the exact bytes in the final partial chunk. Failed skips close their descriptors and report the source failure.
- **Source.** F1, ERROR-1057, ADR-368.
- **Status:** TODO.

### P1W2-NOTIF-01 - Inline notification reply (warm and cold process)
- **Setup:** Two paired Android phones with notifications allowed. Leave a posted conversation notification in the shade when recreating the Flash process.
- **Steps:** Reply inline with Flash running in the background. Post another message and arrange for Android to reclaim the Flash process while its notification remains posted. Reply inline from the retained notification, then repeat with the peer offline. Confirm the process was absent before the cold reply.
- **Pass:** The reply is persisted and appears in the thread, the peer receives it when online (or after it returns for the offline case), the notification updates without a second sound, an empty reply sends nothing, and no crash appears in logcat (`REPLY` tag).
- **Source:** Commit `513baad3`, ADR-369.
- **Status:** TODO.

### P1W2-NOTIF-02 - Conversation notifications and launcher shortcuts
- **Setup:** Android 12+ phone with 3+ active conversations.
- **Steps:** Long-press a chat notification (conversation actions/bubble), long-press the launcher icon, switch the app icon in Settings, and open a conversation from its shortcut.
- **Pass:** The notification ranks as a conversation, the shortcut opens the right chat and carries the current icon after a preset switch, at most the documented number of dynamic shortcuts appear (static shortcuts survive), and reading the chat clears its notification without removing the shortcut.
- **Source:** Commit `513baad3`, ADR-369.
- **Status:** TODO.

### P1W2-NOTIF-03 - Group reply and notice separation
- **Setup:** A group chat with three members; one join request pending.
- **Steps:** Reply inline to a group message; trigger a join request for the same group; long-press the join-request notification.
- **Pass:** The group reply reaches every active member, and the join-request/refused-offer notices never show a reply box.
- **Source:** Commit `513baad3`, ADR-369.
- **Status:** TODO.

### P1W2-NOTIF-04 — Restore Reply after an unsuccessful inline send

- **Setup.** An Android phone with a posted conversation notification and `adb logcat -s REPLY`. Use a debug fixture or debugger to refuse a send or delay engine startup beyond the reply deadline.
- **Steps.** Try a whitespace-only reply, a refused send, and a cold reply during delayed startup. Retry from the original notification after the engine is ready.
- **Pass.** Each unsuccessful attempt clears the spinner and restores Reply without a second alert or an added transcript line. A retry that commits adds the sent text once. A delayed startup does not block the receiver past the deadline.
- **Source.** F2, ADR-369.
- **Status:** TODO.

### P1W2-NOTIF-05 — Remove notification and launcher conversation state

- **Setup.** An Android 12+ phone with active and launcher-cached conversation shortcuts, a group with a valid successful leave flow, and an enrolled test organisation.
- **Steps.** Delete a direct chat, bulk-delete chats, leave a group, revoke a pairing from each side, and exercise successful unenrol and signed credential wipe. Open a chat normally in a separate run.
- **Pass.** Each removal clears the affected notification and shortcut, including shortcuts retained by Android after dynamic eviction. Unenrol and wipe clear conversation shortcuts. The three static shortcuts and unrelated transfer or call notifications survive. Opening a chat clears its notification and keeps its shortcut.
- **Source.** F2, ADR-369.
- **Status:** TODO.

### P1W2-NOTIF-06 — Keep friendly shortcut names and move them across launcher icons

- **Setup.** An Android 12+ phone with four active message conversations and at least one group. Use a launcher that surfaces Flash's dynamic shortcuts.
- **Steps.** Rename the group while its notification is posted, then reply inline. Repeat with a retained notification after process recreation. Switch Flash's launcher icon after a second process recreation and open each displayed conversation shortcut.
- **Pass.** The live renamed title wins, and a cold reply with no projected title retains the friendly label and transcript. The most recent conversations stay within the device's dynamic budget. Their shortcuts move to the enabled launcher alias and open the right thread.
- **Source.** F2, ADR-369.
- **Status:** TODO.

### P1W2-VOICE-01 - Android voice note focus, speed and restart
- **Setup:** Android phone with a voice note in a chat and a second audio app.
- **Steps:** Play a note; start another app's audio or receive a call; unplug headphones; cycle 1x/1.5x/2x; let a note finish and tap play again; try a truncated `.m4a`.
- **Pass:** The note pauses for the call and resumes after it without the bubble showing "finished", unplugging pauses, speed changes take effect without a restart, a finished note restarts at 0:00, and a broken file is silent rather than crashing.
- **Source:** Commit `b73f3d16`, ADR-370.
- **Status:** TODO.

### P1W2-VOICE-02 - Desktop streaming voice playback
- **Setup:** Windows desktop with a 60 s `.wav` and a `.m4a` voice note.
- **Steps:** Play, pause/resume, scrub mid-play, switch 1x -> 1.5x -> 2x while playing, and leave it playing for five minutes.
- **Pass:** Playback starts promptly, the position never jumps backwards, speed changes are audible but smooth, memory stays flat (no 32 MB decode spike), a headless/RDP session stays silent instead of erroring, and release closes the line.
- **Source:** Commit `6ccc3c2b`, ADR-372; Opus deliberately not added.
- **Status:** TODO.

### P1W2-VOICE-03 — Voice completion, focus loss, and replay in both Android surfaces

- **Setup.** An Android phone with two notes, one whose advertised duration exceeds the decoded audio, and an `.m4a` that fails during preparation. Open each note in the chat and in Shared content. Connect headphones and have another app that can take audio focus.
- **Steps.** Seek before first Play. Pause and resume during buffering. Trigger temporary focus loss and then permanent loss or headphone removal. Let the short-decoded note reach actual EOF and replay it. After the malformed note fails, play another note in the other surface.
- **Pass.** The first play starts at the seek target. Transient focus loss holds the playback claim and resumes from the same position. Permanent pause and decode failure release the claim without showing the note as complete. Actual EOF exits the playing state even with inaccurate duration metadata. Replay starts at zero and the other note can take over immediately.
- **Source.** F3, ADR-370 and ADR-372.
- **Status:** TODO.

### P1W2-VOICE-04 — Desktop mixer recovery and continuous streaming across seeks and speed changes

- **Setup.** Windows Desktop with a working audio device, a long AAC note, a short signature chirp, and a way to temporarily remove the primary audio output. Repeat on a Linux Desktop where available.
- **Steps.** Play and rapidly pause/resume, seek during the final audible part, then change speed 1x → 1.5x → 1x. Listen through EOF on the short note. Use a debug fixture to play a long note at 0.5x while observing heap growth. Attempt playback without the mixer, restore the mixer, then play the same note again.
- **Pass.** The UI stays responsive while probing a source or seeking. The last audio is audible, and a paused or seeking clip never hangs on drain. Resume preserves queued audio and a seek discards the stale audio. Speed changes are smooth, 0.5x input retention stays bounded, and the same note plays after the device returns.
- **Source.** F3, ADR-370 and ADR-372.
- **Status:** TODO.

### P1W2-CALLICE-01 - Tiered ICE pre-gathering on a LAN call
- **Setup:** Two enrolled phones on the same Wi-Fi; one pinned to LOW, one HIGH.
- **Steps:** Place a call in both tier states and compare setup time.
- **Pass:** The HIGH-tier call gathers a pool only for relay routes; the LOW-tier call gathers none; setup is not slower and no relay traffic appears on a direct call.
- **Source:** Commit `e90b2d93`, ADR-373, `CallIcePolicy`.
- **Status:** TODO.

### P1W2-CALLICE-02 - Relay-only switch hides the device address
- **Setup:** Two devices on different networks, a configured TURN relay, relay-only ON on device A.
- **Steps:** Call a LAN-reachable peer with relay-only ON; inspect the selected candidate pair; then remove the TURN configuration and try again.
- **Pass:** With TURN the call connects and every selected pair is a relay pair on A's side; without TURN the call is refused with the relay sentence and never falls back to direct; the switch cannot be enabled when no relay exists.
- **Source:** Commit `e90b2d93`, ADR-373.
- **Status:** TODO.

### P1W2-CALLICE-03 - Stale relay-only preference and mid-call tier change
- **Setup:** Relay-only ON, then let the hub/TURN configuration disappear; separately, flip the performance tier during a call with a TURN renewal.
- **Steps:** Try to place a call, turn the switch off, and in the second case watch the renewal log.
- **Pass:** The disabled switch still shows ON and can be turned OFF; outbound calls say why they fail; a mid-call tier flip never breaks the TURN credential renewal (no `setConfiguration` failure).
- **Source:** Commit `e90b2d93`, ADR-373 (JSEP latch).
- **Status:** TODO.

### P1W2-CALLICE-04 - Group call refused before the microphone and the invite

- **Setup:** Two Android phones and one Desktop in a group; a hub configured with **no** TURN server; relay-only ON on device A. Log `GROUP_CALL` and watch the microphone indicator.
- **Steps:** From A, start a group voice call and then try to join an ongoing one. Repeat on Desktop. Then configure a TURN server and retry.
- **Pass:** With no TURN, both hosts refuse instantly with "Calls are set to go through a relay only, but no relay server is configured."; the microphone/camera never opens, no `GroupInvite`/`GroupJoin` is sent (B and Desktop never ring), and the group chat's call button is hidden. With TURN the call starts normally and every leg pre-gathers (Android).
- **Source:** F5, ADR-373 amendment, ERROR-1061.
- **Status:** TODO.

### P1W2-CALLICE-05 - Off-LAN pre-gathering and reactive call buttons

- **Setup:** Two enrolled devices on different networks with a TURN relay; Settings → Calling → "Calls only through a relay" initially OFF. Open a 1:1 chat and a group chat on Desktop and on Android.
- **Steps:** Start a normal off-LAN call and inspect `iceCandidatePoolSize` in the Android log (or the WebRTC stats) — it must be 2, and 4 for a group with two or more legs. Then turn relay-only ON, remove the TURN configuration, and watch both open chats without navigating away; finally restore TURN and turn the switch back on.
- **Pass:** The normal off-LAN call pre-gathers 2 (group: up to 4); after the configuration loses TURN the call buttons disappear from the open 1:1, group, LAN and offline-paired chats on both hosts immediately (Desktop recomposes without a navigation); with TURN restored they reappear; a refused call names the relay cause.
- **Source:** F5, ADR-373 amendment, ERROR-1061.
- **Status:** TODO.

### P1W2-THEME-01 - Import, apply and export a .flashtheme
- **Setup:** Android + Desktop, Settings > Appearance > Theme presets.
- **Steps:** Import a valid preset by pasting/opening it, select it, check both themes, export it, and re-import the exported file.
- **Pass:** The preset applies in light and dark, the clamp notice appears only when the accent was adjusted, the exported file round-trips, and an unknown version or malformed colour is refused with a message.
- **Source:** Commit `0b2de329`, ADR-374.
- **Status:** TODO.

### P1W2-THEME-02 - Hostile theme file
- **Setup:** Same screen.
- **Steps:** Import a >4 KiB file, a name with control/bidi characters, a duplicate variant, an alpha colour and a non-JSON file.
- **Pass:** Every case is refused without a crash; the previous selection stays active.
- **Source:** Commit `0b2de329`, ADR-374.
- **Status:** TODO.

### P1W2-THEME-03 - Preset vs dynamic accent and Reset
- **Setup:** Android 12+ with Dynamic accent enabled.
- **Steps:** Select a preset, then reset Settings to defaults.
- **Pass:** The preset wins while selected (the OS wallpaper accent does not override it), Reset clears it back to the default palette, and a built-in preset does not show a clamp notice.
- **Source:** Commit `0b2de329`, ADR-374.
- **Status:** TODO.

### P1W2-THEME-04 - Imported theme survives preset switches and the real file picker

- **Setup:** Android + Desktop. Prepare a valid `Sunset.flashtheme` file on disk and a `Pulse`-named copy.
- **Steps:** Import `Sunset` with "Choose file" (SAF picker on Android, JFileChooser on Desktop), then select Default, Pulse, Amber and Teal, and return to the Sunset chip. Restart the app and repeat. Try importing the `Pulse`-named file and a file larger than 4 KiB.
- **Pass:** The picker opens a real file chooser; Sunset applies; switching to every built-in and back still applies Sunset (it is never erased); it is still listed after a restart; the `Pulse` file is refused with the "already exists" message; the oversized file is refused without a crash; Desktop export writes the file without freezing the window.
- **Source:** F6, ADR-374 amendment, ERROR-1062.
- **Status:** TODO.

### P1W2-THEME-05 - Extreme imported accent stays visible

- **Setup:** Light theme on Android and Desktop.
- **Steps:** Import a theme whose light accent is `#FFFFFF` (and a second with `#000000`), select it, and inspect the selected chip label, the send button, links, icons and the splash.
- **Pass:** The chip label and links stay readable, icons and indicators remain visible, the clamp notice appears, and the dark-theme counterpart behaves the same with `#000000`.
- **Source:** F6, ADR-374 amendment, ERROR-1062.
- **Status:** TODO.

### P1W2-ACCENT-01 - Per-chat accent legibility
- **Setup:** Android + Desktop, light and dark, including a Custom wallpaper.
- **Steps:** Set a different accent for two chats, open each, and check the title, a group sender name and a quoted reply.
- **Pass:** Only those three surfaces change; text, timestamps and outgoing bubbles do not; the sender name and bar stay readable in both themes; a chat without an accent is unchanged.
- **Source:** Commit `6ce874f1`, ADR-375.
- **Status:** TODO.

### P1W2-ACCENT-03 - Rapid accent changes, cap eviction and restart

- **Setup:** Android + Desktop, a device with many chats (or a seeded 200-entry accent document).
- **Steps:** Change two chats' accents in quick succession from two panes; restart; with the document at 200 entries, set a new chat's accent and check the newest one after a restart.
- **Pass:** Neither concurrent change is lost, both survive a restart, the newest accent is the one that persists at the cap (an older entry is dropped), and opening chats does not re-decode the whole map on every recomposition (no visible jank on a 200-entry document).
- **Source:** F6, ADR-375 amendment, ERROR-1062.
- **Status:** TODO.

### P1W2-ACCENT-02 - Accent persistence and no cross-chat leak
- **Setup:** Two chats.
- **Steps:** Set both accents, restart the app, and save one accent twice from different panes on Desktop.
- **Pass:** Both survive a restart and neither overwrites the other.
- **Source:** Commit `6ce874f1`, ADR-375.
- **Status:** TODO.

### P1W2-FOLDER-01 - Folder filters and empty states
- **Setup:** A mailbox with unread, muted, direct, group and archived chats.
- **Steps:** Switch All/Unread/Direct/Groups and a custom folder; search inside a folder; open the archive.
- **Pass:** Counts match, muted chats stay in Unread, colleagues appear in Direct, search hits are limited to the folder, the bar is hidden while searching or in the archive, and an empty custom folder offers "Choose chats".
- **Source:** Commit `d1db2615`, ADR-376.
- **Status:** TODO.

### P1W2-FOLDER-02 - Folder management
- **Setup:** Same.
- **Steps:** Create two folders, add chats, reorder up/down, delete the selected one, restart.
- **Pass:** Order and membership survive a restart, deleting the selected folder falls back to All, and no chat is duplicated.
- **Source:** Commit `d1db2615`, ADR-376.
- **Status:** TODO.

### P1W2-FOLDER-03 - Archive isolation, stale selection and search scoping

- **Setup:** Two custom folders, one containing a few chats, plus at least one archived chat. Android and Desktop.
- **Steps:** Select a folder, open the archive, go back; delete the selected folder from the sheet; search inside a folder for a body/file term that also matches a chat outside it.
- **Pass:** The archive shows every archived chat (never folder-filtered) and the "Archived" row disappears while a folder is selected; deleting the selected folder returns the bar to All immediately (no dead id, and a newly created `f1` is not auto-selected); folder search never lists or deep-links a chat outside the folder.
- **Source:** F7, ADR-376 amendment, ERROR-1063.
- **Status:** TODO.

### P1W2-FOLDER-04 - Rename, tab visibility, chooser and rapid edits

- **Setup:** A device with several folders and chats; Android DataStore and Desktop properties.
- **Steps:** Rename a folder (including to an existing name and to a blank name); hide one from the bar and re-show it; open a folder's empty state and press "Choose chats"; change membership several times quickly and restart immediately; select a chat (multi-select) while the bar is visible.
- **Pass:** Rename saves a valid unique name and refuses duplicates/blanks; "Hide from bar" removes the chip while keeping the folder in the sheet; the empty-state button opens that folder's chooser; the last edit survives the restart (no stale draft, no out-of-order write); the folder bar is hidden during multi-select; archived chats are not offered in the chooser.
- **Source:** F7, ADR-376 amendment, ERROR-1063.
- **Status:** TODO.

### FOLDERBAR-01 - Shorter chat-list folder bar

- **Setup:** V760 (Android) and the Windows desktop, with at least one custom folder and some unread chats.
- **Steps:** Open Chats. Tap each chip, including near its top and bottom edge, then tap Edit. Repeat with large text (200%) and with reduced motion.
- **Pass:**
  - The bar is visibly shorter: the chips are 32 dp pills and there is no extra band above or below them.
  - Every chip still responds to a tap anywhere within the 48 dp row.
  - The sliding highlight lines up exactly with the selected pill, and the ripple stays inside the pill.
  - Unread counts still roll.
  - At 200% text the labels are not clipped vertically.
- **Source:** `logs/progress.md` 2026-12-06 "Chat list: shorter folder bar".
- **Status:** TODO.

### FILESAVE-01 - Save any received file; open a received APK

- **Setup:** V760 (Android 13) with a debug build from 2026-12-07 or later, and a paired desktop or phone that sends a PDF, a `.bin` or `.zip` of unknown type, and an `.apk`.
- **Steps:**
  1. Long-press each received file and choose Save to Downloads, then open the Files app.
  2. Save the same file twice.
  3. Long-press a file that is still arriving.
  4. Tap the APK. Then turn off "Install unknown apps" for Flash in Settings and tap it again.
- **Pass:**
  - Each file appears in `Download/Flash` with its own name and opens from the Files app.
  - The second save is named "… (1)…" and the toast names it.
  - A file that is still arriving has no Save item.
  - The APK opens the system installer. If Flash is not yet allowed, the installer offers the "Install unknown apps" setting, and after allowing it the install proceeds.
  - Logcat has no "needs to declare permission REQUEST_INSTALL_PACKAGES".
- **Source:** `logs/progress.md` 2026-12-07, ERROR-1137.
- **Status:** TODO.

### P1W2-WALL-01 - Gradient wallpapers and tiers
- **Setup:** Android + Desktop, all wallpapers, ultraLowUi and LOW tiers.
- **Steps:** Apply Aurora and Ember, scroll, and switch to the ultra-low tier.
- **Pass:** The wash and pattern stay viewport-anchored, the day chip/overscroll remain readable, ultraLowUi draws a flat ground, and Custom is unchanged.
- **Source:** Commit `9f8c4f0b`, ADR-377.
- **Status:** TODO.

### P1W2-BUBGRAD-01 - Outgoing bubble wash while scrolling
- **Setup:** A high-tier Android phone and Desktop with a dense thread.
- **Steps:** Fling the thread and watch outgoing bubbles; select and jump-highlight a bubble.
- **Pass:** The wash shifts smoothly with the viewport, no frame spikes on a MEDIUM phone, selection/highlight and text stay readable, and an incoming or minimalChrome/ultraLowUi bubble is unchanged.
- **Source:** Commit `9f8c4f0b`, ADR-377.
- **Status:** TODO.

### P1W2-BUBGRAD-02 - Vertical wash direction and cached wallpaper

- **Setup:** Android + Desktop, a dense thread with outgoing photos and text, a patterned wallpaper (Dots).
- **Steps:** Scroll and fling the thread; compare the wash direction across two outgoing bubbles at different viewport positions; profile frame time with the Dots wallpaper; repeat on an ultra-low tier.
- **Pass:** The wash is a top-to-bottom vertical gradient that shifts with the viewport (not a diagonal stripe), the Dots pattern does not rebuild its grid per frame (no dropped frames while scrolling), and ultraLowUi still draws a flat ground.
- **Source:** F7, ADR-377 amendment, ERROR-1063.
- **Status:** TODO.

### P1W2-ALBUM-01 - Mosaic rendering and viewer order
- **Setup:** A thread with runs of 2, 3, 4 and 5 photos from one sender, plus a day boundary.
- **Steps:** Inspect the mosaics, tap each tile, and swipe across the opened viewer.
- **Pass:** Runs of up to four fold with one timestamp and one reaction dock; a caption, a file, a reply or a day separator keeps its own bubble; the viewer opens at the tapped photo and swipes across the same members in order; TalkBack reads "N photos from ...".
- **Source:** Commit `b67dc9b5`, ADR-378.
- **Status:** TODO.

### P1W2-ALBUM-02 - Anchors, paging and jump-to-message with albums
- **Setup:** A photo-heavy thread with more than one page of history.
- **Steps:** Scroll up to trigger history paging while an album is the first visible row; jump from a quoted reply, a search hit and a pinned banner to a photo inside an album.
- **Pass:** No scroll jump on prepend, paging fires at the right row, and every jump lands on the album holding the target.
- **Source:** Commit `b67dc9b5`, ADR-378, ERROR-1055.
- **Status:** TODO.

### P1W2-ALBUM-03 - Album reactions, selection and failures
- **Setup:** An album from another member and an outgoing photo that fails to send.
- **Steps:** React from the album dock, enter selection mode and tap the mosaic, and inspect the failed photo.
- **Pass:** The reaction is attributed to the newest photo and the details sheet matches it; selection toggles every member; a failed or pending photo keeps its own retryable bubble.
- **Source:** Commit `b67dc9b5`, ADR-378.
- **Status:** TODO.

### P1W2-ALBUM-04 - Album selection, reactions across members and tile-aware actions

- **Setup:** An album of four photos from another member, with a reaction on the second photo. Android + Desktop.
- **Steps:** Long-press the third tile and open Reply/Pin/Message Info; choose "Select multiple"; tap the mosaic in selection mode; react to the emoji that already exists on the second photo and then to a new one; right-click the mosaic on Desktop; jump to the album from a search hit.
- **Pass:** Reply/Pin/Info act on the third photo; "Select multiple" selects all four; one tap selects/deselects the whole mosaic in a single update (no half-selected state); the merged dock shows the reaction from the second photo, toggling it removes it from the second photo, and a new reaction lands on the newest; right-click opens the same actions as a bubble; the jump highlights the whole mosaic.
- **Source:** F7, ADR-378 amendment, ERROR-1063.
- **Status:** TODO.

### P1W2-ALBUM-05 - Day-first albums, same-name senders and outgoing chrome

- **Setup:** A thread where the first photo of a day is followed by two more within a minute; two group members with the same display name; an outgoing album whose message was delivered/read.
- **Steps:** Inspect the first-photo-of-day run; send photos from both same-named members; check the outgoing album's timestamp row and its wash while scrolling.
- **Pass:** The day label renders above a folded album (the first photo of the day can start it); the two same-named senders' photos never fold together; the outgoing album shows the delivery tick/icon beside its timestamp and the same viewport-anchored wash as a bubble.
- **Source:** F7, ADR-378 amendment, ERROR-1063.
- **Status:** TODO.

### P1W2-MOTION-01 - Shared-bounds hero open and close

- **Setup:** A chat with photos at the top, middle and bottom of the list; Android and Desktop; HIGH tier and reduced motion on.
- **Steps:** Tap a photo, close the viewer, tap a photo that is partly off-screen, then repeat with reduced motion and with the ultra-low tier.
- **Pass:** The viewer grows from the tapped thumbnail and shrinks back to it, with no flash or jump; a tile that scrolled away falls back to a plain fade; reduced motion and the ultra-low tier never run the hero; no frame spike on a MEDIUM phone.
- **Source:** T8, ADR-379.
- **Status:** TODO.

### P1W2-MOTION-02 - Composer-to-bubble send morph and its fallbacks

- **Setup:** A HIGH-tier device with motion on; a slow device/large thread for the burst case.
- **Steps:** Send one short text; then send a text while a reply is quoted, send a photo, send three messages quickly, and send with `minimalChrome`/ultra-low/reduced motion.
- **Pass:** A single text send shows the 180 ms overlay into the new bubble while the message is already persisted; reply/photo/multi-send/restricted tiers insert normally with no overlay; the destination bubble is hidden only during the overlay and reappears even if the echo is replaced.
- **Source:** T8, ADR-379.
- **Status:** TODO.

### P1W2-MOTION-03 - Reaction flight cap and cancellation

- **Setup:** A dense thread; motion on.
- **Steps:** Pick several reactions quickly from the focus overlay, react to a message near the edge, and switch chats while a glyph is in flight.
- **Pass:** The glyph flies from the tapped emoji to the bubble and the count updates immediately; at most three glyphs are in the air and the oldest is dropped; a target outside the viewport or a chat switch cancels the flight; no row height changes; reduced motion skips it.
- **Source:** T8, ADR-379.
- **Status:** TODO.

### P1W2-GLASS-01 - Chrome material across API levels, tiers and privacy surfaces

- **Setup:** Android API 24/30, 31/32 and 33+ devices plus Windows Desktop; light and dark; all wallpapers; the ultra-low, LOW and HIGH tiers.
- **Steps:** Open a chat and inspect the header and composer over each wallpaper; switch the tier; open Settings → security/enrolment dialogs; enable reduced motion.
- **Pass:** The header/composer use the role tint with a visible top rim and bottom hairline and keep the primary text at AA contrast; HIGH shows the tint, LOW/ultra-low/reduced motion keep today's opaque surfaces; no bubble, password, security or enrolment sheet becomes translucent; Desktop draws the crisp tint; no frame-rate regression while scrolling.
- **Source:** T9, ADR-380.
- **Status:** TODO.

### P1W2-GLASS-02 - Live backdrop blur / AGSL material (unblocked by ADR-403)

- **Setup:** An API 31+ HIGH-tier Android phone (plus an API 29/30 phone and a GPU Desktop) with "Translucent chat bars" enabled.
- **Steps:** Scroll a long chat under the header and composer; confirm the captured strip excludes the IME, overlays, dialogs, and security sheets; leave the chat idle and profile captures; verify API < 31 and software desktop fall back cleanly to Tint. See `docs/plans/CHROME-BACKDROP-BLUR.md` and `BLUR-01..10` / `BLUR-SIGNOFF`.
- **Pass:** The blur is bounded to the header/composer strip (`16 dp` radius, `1/4` downsample), an idle settled chat performs zero redundant captures or blur passes (`BLUR-03`), `BlurEffect` is reused for unchanged bounds, WCAG contrast holds (`4.5:1` text / `3:1` icons), and API < 31 / software desktop fall back cleanly to Tint (`BLUR-04`, `BLUR-07`).
- **Source:** T9, ADR-380 (amended 2026-12-13), ADR-403, `docs/plans/CHROME-BACKDROP-BLUR.md`.
- **Status:** TODO.

## 2026-12-01 — Desktop video call log review

Source: `docs/audit/2026-12-01-desktop-video-call-log-review.md` (ERROR-1092..1099). Nothing was fixed in code; these
checks capture evidence and verify the future fixes.

### CALLLOG-01 - Classify the low incoming video frame rate

- **Setup:** Windows desktop and the Android phone on the same Wi-Fi; logs captured on **both** devices from before the call starts.
- **Steps:** Place a 1:1 video call for 60 s; hold the phone still, then move it; note when the phone switches to 540p/720p.
- **Pass:** The cause of the 4-7 fps incoming video is named as phone-side (camera/encoder output rate on the phone log) or desktop-side (frames received vs decoded vs drawn), with the log lines quoted. After a fix, incoming video stays at or above 20 fps on a clean LAN.
- **Source:** ERROR-1099; audit §3.2.
- **Status:** TODO.

### CALLLOG-02 - Per-process CPU and GPU during a 1:1 video call

- **Setup:** Windows desktop, Task Manager Details tab with the CPU and GPU engine columns, call stats panel closed.
- **Steps:** Record 60 s idle, then 60 s of a 1:1 video call; note the top processes and which GPU engine (3D, Video Decode, Video Encode, Copy) is busy.
- **Pass:** A table of CPU % per process (Flash, camera service, audio service, DWM) and the busy GPU engine is recorded in `logs/experiments.md`, so the fixes target the real consumer.
- **Source:** ERROR-1093; audit §4.1, §4.3.
- **Status:** TODO.

### CALLLOG-03 - Before/after measurement for each CPU/GPU fix

- **Setup:** Same as CALLLOG-02; one build per fix (A-F in the audit §4.4).
- **Steps:** Repeat CALLLOG-02 for each fix.
- **Pass:** Each fix has its own EXP entry with before/after CPU and GPU numbers; a fix without a measured gain is not kept.
- **Source:** ERROR-1093; audit §4.4.
- **Status:** TODO.

### CALLLOG-04 - No virtual-adapter ICE candidates

- **Setup:** Windows desktop with the VirtualBox and Hyper-V adapters enabled.
- **Steps:** Place a 1:1 video call.
- **Pass:** No `error 10051` / "Failed to send STUN ping" lines for the 192.168.56.x or 172.x virtual adapters; the signalled candidates contain no virtual-adapter addresses.
- **Source:** ERROR-1094; audit §2.1.
- **Status:** TODO.

### CALLLOG-05 - A/V drift shows a plausible value

- **Setup:** Any 1:1 video call after the ERROR-1092 unit fix.
- **Steps:** Read the `CALL_DIAG ... avDrift=` values for 60 s.
- **Pass:** `avDrift` stays in double-digit to low three-digit milliseconds, never six or seven digits.
- **Source:** ERROR-1092; audit §3.1.
- **Status:** TODO.

## 2026-12-03 — Cross-department relay fix (XDEPT-01..10)

Source: `docs/plans/CROSS-DEPARTMENT-RELAY-FIX.md` §10 (`ADR-386`, `ERROR-1100`, `ERROR-1096`). Device/manual acceptance tests for re-enrolment across departments, anchored sealing-key rotation, and hidden-department `externalContact` enforcement.

### XDEPT-01 — Cross-department re-enrolment reaches peer via relay within 60 s

- **Setup:** Phone P and desktop D enrolled in departments A and A of the same Hub; chat works. Disconnect LAN (relay only).
- **Steps:** P leaves the organisation and re-enrols into department B via invite. Within 60 s, D sends text to P and P sends text to D through the relay.
- **Pass:** Both messages arrive. `chat.path path=hub` on the sender. No manual key confirmation is needed if P and D are paired or ORG-anchored (D3); `hub.sealing.rotated` appears when rotating.
- **Source:** `CROSS-DEPARTMENT-RELAY-FIX.md` §10, ADR-386, ERROR-1100.
- **Status:** TODO.

### XDEPT-02 — Unanchored peer still requires manual key confirmation

- **Setup:** Same as `XDEPT-01`, except P and D have never paired and D has no verified `OrgMemberStatement` for P.
- **Steps:** P leaves and re-enrols into B; D sends to P through the relay.
- **Pass:** D shows `"security key changed, confirm"` (`HubWaitReason.KEY_CHANGED`). After confirming, the message delivers.
- **Source:** `CROSS-DEPARTMENT-RELAY-FIX.md` §10, D3, ADR-386.
- **Status:** TODO.

### XDEPT-03 — Hidden closed department shows honest reason and blocks Hub traffic

- **Setup:** P's new department B is marked hidden, and B's head has NOT enabled `"Members can be contacted from other departments"` (`externalContact = false`).
- **Steps:** D (in department A) attempts to send a message to P through the Hub, and P attempts to send to D.
- **Pass:** D shows `"This colleague can't be reached through the Hub. Their department may be hidden or closed to other departments."` (never a silent wait). Nothing is delivered through the Hub in either direction.
- **Source:** `CROSS-DEPARTMENT-RELAY-FIX.md` §10, D6–D7, ADR-386.
- **Status:** TODO.

### XDEPT-04 — Queued messages during re-enrolment arrive once in order

- **Setup:** Phone P and desktop D enrolled on the Hub, LAN disconnected.
- **Steps:** D sends 10 sequential messages to P while P is leaving and re-enrolling into department B.
- **Pass:** All 10 messages arrive at P once, in order, after the move completes.
- **Source:** `CROSS-DEPARTMENT-RELAY-FIX.md` §10, §2.7.
- **Status:** TODO.

### XDEPT-05 — Re-enrolling back into original department leaves no stale department state

- **Setup:** Continuation of `XDEPT-01` (P in department B).
- **Steps:** P leaves and re-enrols back into department A; D chats with P via relay within 60 s.
- **Pass:** Same as `XDEPT-01`; no stale department B appears anywhere on D.
- **Source:** `CROSS-DEPARTMENT-RELAY-FIX.md` §10, D1/D5.
- **Status:** TODO.

### XDEPT-06 — Hub restart between unenrol and re-enrol

- **Setup:** Phone P and desktop D enrolled on the Hub, LAN disconnected.
- **Steps:** P leaves (`unenrol`), restart the Hub server, then P re-enrols into department B and D chats with P via relay.
- **Pass:** Same as `XDEPT-01`.
- **Source:** `CROSS-DEPARTMENT-RELAY-FIX.md` §10, Phase 1.
- **Status:** TODO.

### XDEPT-07 — Hub-linked group works across hidden closed department (Q2b / ERROR-1096)

- **Setup:** A Hub-linked group containing P and D (`GROUP_SEALED_V1`).
- **Steps:** P moves to hidden department B (with `externalContact` off), then P and D send group messages both ways.
- **Pass:** Group messages flow both ways without blocking on `LEGACY_MEMBERS_PRESENT`. Closes `ERROR-1096` once verified.
- **Source:** `CROSS-DEPARTMENT-RELAY-FIX.md` §10, Q2b, ERROR-1096.
- **Status:** TODO.

### XDEPT-08 — Admin console lists re-enrolled device only under new department

- **Setup:** P moved from department A to department B via re-enrolment.
- **Steps:** Open the Hub Admin Console and inspect Devices and People.
- **Pass:** P is listed under department B only, in both Devices and People, with no old department A admin/group scope remaining.
- **Source:** `CROSS-DEPARTMENT-RELAY-FIX.md` §10, Phase 1.
- **Status:** TODO.

### XDEPT-09 — Enabling external contact opens relay reachability without restart

- **Setup:** Continuation of `XDEPT-03` (B hidden, `externalContact = false`, D and P open).
- **Steps:** B's head switches on `"Members can be contacted from other departments"` in the Admin Console; do not restart either app.
- **Pass:** Within 60 s, D and P chat both ways through the relay with no app restart.
- **Source:** `CROSS-DEPARTMENT-RELAY-FIX.md` §10, D7 / Phase 4A.
- **Status:** TODO.

### XDEPT-10 — Another department's head cannot toggle external contact

- **Setup:** Two departments A and B with separate department heads (`DEPT_ADMIN`).
- **Steps:** A head of department A attempts to change department B's `externalContact` switch via the API or console.
- **Pass:** Request is refused (`403 ERR_FORBIDDEN`); department B's setting is unchanged, and the audit log records no change.
- **Source:** `CROSS-DEPARTMENT-RELAY-FIX.md` §10, D7 / Phase 4A.
- **Status:** TODO.

### XDEPT-11 — Sealing-key rotation across an app restart (ERROR-1105)

- **Setup:** D and P enrolled, LAN off. Case A: P is ORG-anchored for D (verified `OrgMemberStatement`), not paired. Case B: the same, but P's identity key is replaced on the Hub (re-enrol P from a reinstalled app so it has a new identity key).
- **Steps:** D sends to P once (the pin and its identity are stored). Force-stop and reopen D. Case A: P re-enrols with a new sealing key but the same identity; D sends. Case B: P comes back with a new identity and a new sealing key; D sends.
- **Pass:** Case A: the message is sent with no prompt, and `hub.sealing.rotated auto=true` appears on D. Case B: D shows the "security key changed" prompt (`HubWaitReason.KEY_CHANGED`), nothing is sent until it is confirmed, and no `hub.sealing.rotated` line appears.
- **Source:** ERROR-1105, review X1 (`docs/audit/2026-12-05-implemented-plans-review.md`), ADR-386 D3.
- **Status:** TODO.

## 2026-12-03 — Name-change integration (NAME-01..10)

Source: `docs/plans/NAME-CHANGE-INTEGRATION.md` §10 (`ADR-387`, `ERROR-1101`). Device/manual acceptance tests for device rename propagation to Hub, directory, Admin Console, and colleagues across Android and Desktop, including offline queueing, admin lock/unlock, hostile input cleaning, and duplicate disambiguation.

### NAME-01 — Enrolled Android rename reaches Hub console and People within 10 s

- **Setup:** Enrolled Android phone A connected to Hub.
- **Steps:** Settings -> rename device to `"Aurora"`.
- **Pass:** Within 10 s Hub Admin Console Devices shows `"Aurora"`; People list shows `"Aurora"`; log records `PUT /api/v1/device/name` `200`.
- **Source:** `NAME-CHANGE-INTEGRATION.md` §10, ADR-387, ERROR-1101.
- **Status:** TODO.

### NAME-02 — Colleague sees updated name across People, chat, and call screens

- **Setup:** After `NAME-01`, enrolled phone B (colleague on the same Hub).
- **Steps:** Open People and a chat/call screen with phone A on phone B.
- **Pass:** Phone B shows `"Aurora"` after at most one sync interval; no screen shows the old name.
- **Source:** `NAME-CHANGE-INTEGRATION.md` §10, D8, ADR-387.
- **Status:** TODO.

### NAME-03 — Enrolled Desktop rename reaches Hub, phones, and LAN without restart

- **Setup:** Enrolled Desktop and enrolled phones A and B on the same Hub and LAN.
- **Steps:** Rename Desktop in Desktop Settings.
- **Pass:** Hub, phone A, and phone B show the new name; Desktop's own hello and Nearby entry on LAN show it without restart.
- **Source:** `NAME-CHANGE-INTEGRATION.md` §10, D6, ADR-387.
- **Status:** TODO.

### NAME-04 — Offline rename queues persistently and flushes on reconnect

- **Setup:** Enrolled phone A with Hub connection active.
- **Steps:** Put phone A in airplane mode, rename device, then disable airplane mode to reconnect.
- **Pass:** New name reaches the Hub after reconnect; no error toast is shown; Hub audit log records one `device.name.change`.
- **Source:** `NAME-CHANGE-INTEGRATION.md` §10, D7, ADR-387.
- **Status:** TODO.

### NAME-05 — Admin rename locks device name until admin unlocks

- **Setup:** Enrolled phone A connected to Hub; admin signed into Hub Admin Console.
- **Steps:** Admin renames A in the console; inspect A's Settings and attempt a self-rename on A; then admin clicks `"Unlock name"` and A renames again.
- **Pass:** Hub, directory, and peers update; A shows `"Name set by your organisation"` and self-rename is refused (`409`) with that notice; after `"Unlock name"`, A can rename itself again.
- **Source:** `NAME-CHANGE-INTEGRATION.md` §10, D5, ADR-387.
- **Status:** TODO.

### NAME-06 — Paired-only (non-ORG) LAN rename updates both Android and Desktop

- **Setup:** Paired-only (not enrolled in ORG) peers on LAN (Android and Desktop).
- **Steps:** Peer renames on LAN, then starts a new session.
- **Pass:** Paired peer's chat title, group member rows, notification, and call screen update at next session on BOTH Android and Desktop.
- **Source:** `NAME-CHANGE-INTEGRATION.md` §10, Phase 4, ADR-387.
- **Status:** TODO.

### NAME-07 — Hostile rename input is sanitised and bounded without layout break

- **Setup:** Enrolled device (Android or Desktop).
- **Steps:** Rename to a hostile string containing control chars, RTL bidi override, 500 chars, and ZWJ emoji.
- **Pass:** Stored and displayed name is cleaned by `HubNames.clean`, at most 128 Unicode code points, never blank, and causes no layout break.
- **Source:** `NAME-CHANGE-INTEGRATION.md` §10, D3, ADR-387.
- **Status:** TODO.

### NAME-08 — Identical peer names show 4-character disambiguator

- **Setup:** Two distinct enrolled or paired devices with the same display name.
- **Steps:** Open People, Nearby, and shared group-member lists.
- **Pass:** Lists show the 4-character fingerprint disambiguator suffix (e.g. `"Sam (a1f3)"`) on both distinct entries, while unique names remain unsuffixed.
- **Source:** `NAME-CHANGE-INTEGRATION.md` §10, D8, ADR-387.
- **Status:** TODO.

### NAME-09 — New app against pre-change Hub degrades gracefully

- **Setup:** Old Hub build (without `PUT /api/v1/device/name`, returning `404`/`405`) + new app build.
- **Steps:** Rename the enrolled device locally in Settings and observe app logs.
- **Pass:** Rename works locally; no error is shown to the user; no retry storm appears in the log.
- **Source:** `NAME-CHANGE-INTEGRATION.md` §10, §5.3, D7.
- **Status:** TODO.

### NAME-10 — Rapid burst of 5 renames converges on last name without spam

- **Setup:** Enrolled device connected to Hub.
- **Steps:** Rename the device 5 times quickly in succession.
- **Pass:** Hub ends with the 5th (last) name; peers converge on it; Hub log shows no more than a few `PUT /api/v1/device/name` calls.
- **Source:** `NAME-CHANGE-INTEGRATION.md` §10, D7, ADR-387.
- **Status:** TODO.

### NAME-11 — Re-enrolling keeps an admin-locked name (ERROR-1104)

- **Setup:** An enrolled phone whose name an administrator changed in the console (the name is locked).
- **Steps:** On the phone, leave the organisation, rename the device in Settings, then re-enrol with a new invite.
- **Pass:** The console's Devices and People, and colleagues, still show the administrator's name, and the console still shows it as locked. A rename on the phone is refused as before. After an administrator unlocks the name, the same sequence takes the phone's new name.
- **Source:** ERROR-1104, review N1 (`docs/audit/2026-12-05-implemented-plans-review.md`), ADR-387 D5.
- **Status:** TODO.

## 2026-12-04 — Chat bubble upgrade baseline & verification (`BUB-*`)

### BUB-PERF-01 — 2,000-message scroll frame baseline vs B1–B7 comparison (slowest phone & desktop)

- **Setup:** Installed release/benchmark build of Flash on the slowest owned Android device (and Windows desktop host) with a seeded 2,000-message mixed conversation (`FlashStressMath` mix: grouped text runs, jumbo emoji, links, quoted replies, media, inline & docked reactions).
- **Steps:** Clear frame stats (`adb shell dumpsys gfxinfo com.transfer.flash reset`), perform repeated flings across the 2,000-message thread (and run `:benchmark` `FrameTimingMetric` when seeded conversation title is provided), then capture `dumpsys gfxinfo` and Desktop frame timings.
- **Pass:** Frame time P90 and janky-frame percentage are no worse than the Phase 0 baseline + 5 %, with smooth 60 Hz scroll and zero per-frame allocation spikes.
- **Source:** `CHAT-BUBBLES-TELEGRAM-UPGRADE.md` §5.4, §10, `EXP-144`, `ADR-388`.
- **Status:** TODO (pre-change baseline cannot be captured in Phase 0 without product-code test wiring on V760 `2.3.2` — see `EXP-144`).

### BUB-01 — Grouped bubble corners (LTR, light & dark, wash & border)
- **Setup:** Installed Android & Desktop debug builds showing `SINGLE`, `TOP`, `MIDDLE`, and `BOTTOM` message runs for both incoming and outgoing bubbles (`Default Light`, `Default Dark`, `minimalChrome`, `ultraLowUi`).
- **Pass:** Sender-side abutting corners use 6 dp (`FlashShapes.bubbleInnerRadius`), outer corners keep 20 dp, only `SINGLE`/`BOTTOM` draw tails, outgoing gradient wash and incoming hairline border trace the grouped outline cleanly, and `ultraLowUi` stays plain rounded.
- **Status:** TODO.

### BUB-02 — Grouped bubble corners in RTL layout
- **Setup:** Android & Desktop switched to an RTL locale (e.g., Arabic) showing incoming and outgoing runs.
- **Pass:** Inner 6 dp corners and tails mirror onto the physical sender side without visual seams or clip artifacts.
- **Status:** TODO.

### BUB-03 — Inline timestamp and delivery status across wrapping and scaling
- **Setup:** Short messages (`"ok"`), multi-line messages with short last lines, full last lines, messages ending with `\n`, invite cards, RTL strings, and 200 % font scaling on Android & Desktop.
- **Pass:** Timestamp + delivery status sit inline on the last line whenever trailing room permits without clipping/overlap, wrap cleanly onto a trailing row otherwise, and remain accessible/readable at 200 % font scale.
- **Status:** TODO.

### BUB-04 — Large emoji-only messages (`1–3` hero emoji vs `4+` & exclusions)
- **Setup:** Send/receive `😀`, `😀👍`, `👨‍👩‍👧‍👦🎉🔥`, `😀😀😀😀`, text `"1"`, `"#1"`, emoji + reply, emoji + attachment, and toggle `minimalChrome` and `ultraLowUi`.
- **Pass:** 1–3 pure emoji render at scaled hero sizes without a bubble fill (with translucent timestamp pill, or pill-less in `minimalChrome`), 4+ emoji and digits/replies/attachments/`ultraLowUi` render inside standard bubbles, and selection highlight/long-press/swipe remain functional.
- **Status:** TODO.

### BUB-05 — Per-sender colours in groups (`FlashAvatar` & quoted replies parity)
- **Setup:** Group chat with >=5 distinct members including two members sharing a display name (`senderId` differs), plus quoted replies between members and outgoing replies in Light & Dark themes.
- **Pass:** Each member's `FlashAvatar`, group header name, and incoming quoted-reply bar/name share the same hue; distinct `senderId`s diverge cleanly; outgoing quote cards keep `chatTextOutgoing`; 1:1 DMs and `ultraLowUi` remain unchanged.
- **Status:** TODO.

### BUB-06 — Per-chat accent precedence and restore in groups (`ADR-375` / Q2)
- **Setup:** Active group chat with per-sender colors; apply a per-chat accent via Chat Appearance sheet, inspect headers and incoming replies, then clear the accent back to default.
- **Pass:** Active per-chat accent overrides per-sender header and reply accents consistently; clearing the accent immediately restores per-sender colors.
- **Status:** TODO.

### BUB-07 — Double-tap quick reaction (`👍`) and zero-delay selection mode
- **Setup:** Double-tap an incoming/outgoing message (including one with an existing `❤️` reaction), enter multi-select mode and tap messages rapidly, and double-tap a `Pending` / `Failed` / left-group message.
- **Pass:** Double-tap toggles `👍` independently without removing other reactions; single taps in selection mode toggle immediately with zero double-tap delay; `Pending`/`Failed`/inactive-group messages ignore double-tap with no haptic.
- **Status:** TODO.

### BUB-08 — Quick-reaction accessibility (`TalkBack`) and Desktop media/mouse checks
- **Setup:** TalkBack enabled on Android (`"React with 👍"` custom action), plus Desktop mouse right-click and single-tap photo grid tiles.
- **Pass:** TalkBack exposes and triggers `"React with 👍"`; single-tapping photos opens the media viewer once without accidental reaction or double-open; Desktop secondary-click still opens the context menu cleanly.
- **Status:** TODO.

### BUB-09 — Tappable links, IDN Punycode confirmation dialog, and contextual `Copy link`
- **Setup:** Messages containing `https://...`, `www.`, bare domains with parens, `mailto:`, `tel:`/`+1-555-0100`, an IDN homograph (`https://аррӏе.com/login`), a Flash group invite URI, an unsupported scheme (`ftp://...`), search highlight overlaps, and quoted reply links.
- **Pass:** Every external link tap opens `"Open this link?"` showing full URI, scheme, host, and Punycode `xn--` warning for IDN hosts plus Cancel / Copy / Open; invite links route to the in-app join flow; unsupported schemes toast safely without crash; long-press offers `"Copy link"`; selection mode disables link navigation; quoted replies remain non-clickable.
- **Status:** TODO.

### BUB-10 — In-bubble reactions vs external dock (`D8`) and last-bubble anchor (`DT-05`)
- **Setup:** Messages with 1, 2, 3, and 4+ reactions across short text, wrapping text, media messages, jumbo emoji, `minimalChrome`, and `ultraLowUi`; react to the bottommost message while scrolled at bottom and while scrolled up.
- **Pass:** Fitting text-message reactions (`<=3` normal / `<=2` at `>=150 %` font scale) render inside the bubble (`INLINE_WITH_REACTIONS` or `REACTIONS_ROW`) and NEVER duplicate the external `FlashReactionsDock`; `4+` chips / media / jumbo emoji / `minimalChrome` / `ultraLowUi` dock externally; scrolling/bottom-stick stays steady when reacting.
- **Status:** TODO.

### BUB-11 — Theme & tier visual matrix across `B1–B7`
- **Setup:** Verify `Default Light`, `Default Dark`, custom imported `.flashtheme` presets (extreme bright/dark accents), `minimalChrome`, `ultraLowUi`, and 200 % font scale across representative `B1–B7` messages on Android & Desktop.
- **Pass:** All bubble fills, sender names, inline links, gradient wash stops, and in-bubble reaction chips stay legible with zero clipping or contrast regressions.
- **Status:** TODO.

### BUB-12 — Accessibility & low-brightness OLED contrast audit (`B1–B7`)
- **Setup:** Low-brightness dark theme on OLED device with TalkBack focus traversal and large text/display size.
- **Pass:** Focus order moves logically through bubble body, links, in-bubble chips, and metadata; contrast targets (`4.5:1` text/links/counts, `3:1` bars/chips) hold visually on dark surfaces.
- **Status:** TODO.

---

## 2026-12-04 — Overflow menu Telegram parity captures & `M2` gate (`PARITY-OVF-*`)

> **Updated 2026-12-13.** The owner waived the implementation hold on all five M2 sites, including the separate
> context recording prerequisite (ADR-389). The original evidence requirements still apply to parity claims.
> Linux host scenes do not satisfy the phone, native desktop or owner review checks below.

### PARITY-OVF-01 — Reference vs Flash static geometry & anchor `screencap` (`T1–T2`)
- **Setup:** Capture Telegram Android and Flash (`M1` `FlashConversationMenu`) on a physical Android phone in LTR & RTL plus near bottom anchor; measure popup width, corner radius, paddings, icon size, row height, and `⋮` anchor offset (`±1 dp` / `±2 dp`).
- **Pass:** Measured pixels match `docs/ui/parity/overflow-menu/geometry.md` within `T1` (`±1 dp`) and `T2` (`±2 dp`), or tokens are adjusted + `docs/ui/parity/overflow-menu/geometry.md` updated.
- **Status:** TODO (blocked on attached phone).

### PARITY-OVF-02 — 240 fps open reveal, decelerate curve & per-item cascade (`T3–T7`)
- **Setup:** Record 240 fps video (`ffmpeg` frame dump to `E:\FlashWork\parity\overflow-menu\`) tapping `⋮` on Telegram and Flash; extract `t_first`, `t_50`, `t_settle`, overshoot, curve RMS, and item stagger order/offsets.
- **Pass:** Meets `TELEGRAM-PARITY-STANDARD.md` §4 tolerances `T3–T7`; numeric frame measurements recorded in `EXP-145` & `docs/ui/parity/overflow-menu/README.md`.
- **Status:** TODO (blocked on attached phone + `ffmpeg`).

### PARITY-OVF-03 — Dismiss choreography & immediate action dispatch (`T8` / `G2–G5`)
- **Setup:** Record 240 fps dismiss paths: item tap (e.g. `Search in conversation`), outside tap, system Back gesture/button, and rapid anchor re-tap.
- **Pass:** Selected action runs synchronously on tap frame without waiting for the 150 ms exit slide/fade; close timing & -5 dp drift satisfy `T3–T8`.
- **Status:** TODO (blocked on attached phone + `ffmpeg`).

### PARITY-OVF-04 — Mid-flight interruption & spam stress (`T9` / `G6`)
- **Setup:** Interrupt open at ~50% (`expanded` flip to `false`), reopen mid-close, and toggle 10× rapidly on physical phone.
- **Pass:** Zero visible frame step jump `> 2%`, zero stuck invisible menu, zero crash.
- **Status:** TODO (blocked on attached phone).

### PARITY-OVF-05 — Slowest phone jank (`dumpsys gfxinfo` / allocation profiler, `T10–T11`)
- **Setup:** Run `dumpsys gfxinfo` reset/framestats and Studio allocation profiler over 10 consecutive open/close cycles on the slowest phone (`EXP-145`).
- **Pass:** Flash jank % <= Telegram, `P90` frame overrun <= 0, and 0 per-frame heap allocations during steady open/close frames.
- **Status:** TODO (blocked on attached phone).

### PARITY-OVF-06 — TalkBack, 200% font scaling & `reduceMotion` on device
- **Setup:** Enable TalkBack + `200%` font scale + Android `ANIMATOR_DURATION_SCALE = 0` on phone; traverse and dismiss `FlashConversationMenu`.
- **Pass:** Pane title announces `"Conversation menu"`, every item stays single-node `Button` `>= 48.dp`, wraps cleanly at `200%`, and snaps immediately when `reduceMotion` is on.
- **Status:** TODO (blocked on attached phone).

### PARITY-OVF-120HZ — `StartupBenchmark.conversationOverflowMenu120Hz` on 120 Hz phone (`:benchmark`)
- **Setup:** Attach 120 Hz phone and run `:benchmark:connectedBenchmarkAndroidTest` filtering `conversationOverflowMenu120Hz` with `flash.benchmark.conversationTitle` seeded.
- **Pass:** 20 open/close cycles complete with zero missed/jank frame spikes above reference baseline in `EXP-145`.
- **Status:** TODO (blocked on attached 120 Hz device).

### PARITY-OVF-DESK — Desktop 60 Hz pointer, hover, keyboard, `640x480` & `150%` DPI capture (`T12`)
- **Setup:** Capture side-by-side 60 Hz video of `tdesktop` vs Flash Desktop (`100%` & `150%` DPI, `640x480` viewport): hover highlight, `Up`/`Down`/`Home`/`End`, `Enter` activation, `Esc` focus return to `⋮`.
- **Pass:** Pointer, keyboard, and DPI behavior match Desktop parity checklist in `docs/ui/conversation-overflow-menu.md` with zero clipping.
- **Status:** TODO.

### PARITY-OVF-SIGNOFF — Owner side-by-side 1× & 0.25× sign-off (implementation hold waived 2026-12-13)
- **Setup:** Produce 1× & 0.25× side-by-side comparison videos (`Android` + `Desktop`) from `PARITY-OVF-01..06`, `PARITY-OVF-120HZ`, and `PARITY-OVF-DESK` for owner review.
- **Pass:** Owner explicitly marks `PARITY-OVF-SIGNOFF` PASS after reviewing both platforms.
- **Status:** TODO (implementation hold waived, sign-off still owed).
- **Original sequencing (owner Q4, restated 2026-12-05, superseded 2026-12-13):** after sign-off, only the menus that open from a button (anchored, like `⋮`) move straight to `FlashPopupMenu`. Menus that open where you long-press or right-click (for example the chat-list row) each need their own Telegram recording and parity addendum first (`CHAT-BUBBLES-TELEGRAM-UPGRADE.md` Phase 10 step 3). Flash keeps its Tick on menu items (Q5).

## 2026-12-13 — Remaining overflow menus (OVF-M2)

All five checks follow ADR-389, UI-079 and `CHAT-BUBBLES-TELEGRAM-UPGRADE.md` Phase 10.
On each supported host try light and dark, RTL, 200% text, reduced motion and ultra-low UI. Check an
edge anchor, keyboard traversal, Escape or outside cancellation, and Back and TalkBack on Android.
Each action must be one labelled button, at least 48 dp tall, with one Tick when enabled and none with
haptics off. Cancellation returns focus without dispatch. No clipping, duplicate action or stuck popup.

### OVF-M2-ROW — Chat context menu
- **Setup:** Desktop chat list and search results with pinned, muted, read, unread and archived chats. Also check Android long-press.
- **Steps:** Right-click near opposite ends of a row, including the last row. Try Pin, Mute, Mark as read, Archive, Select and Delete. Cancel Delete. Repeat during selection. Record Telegram and Flash context gestures per the parity standard and update the UI-079 addendum.
- **Pass:** Start inset is 16 dp where space permits and the bottom row flips above. Labels and availability follow the chat, only unread chats offer Mark as read, Delete is separated and red, and no other chat changes. Long-press selects. Selection mode suppresses the popup. Attach the comparison and document deviations.
- **Status:** TODO.

### OVF-M2-SELECT — Compact selection bar
- **Setup:** Select chats in normal and archived views at 390 dp and 408 dp.
- **Steps:** Use More to mark as read and archive or unarchive, then widen while open and shrink again.
- **Pass:** The two actions target only selected chats. At 408 dp actions are inline, Delete stays separate and the popup does not reopen on shrink.
- **Status:** TODO.

### OVF-M2-NEW — Chat-list New button
- **Setup:** Enrolled and unenrolled devices, with and without department group access.
- **Steps:** Open + and try New chat, New group, Join with link and Department groups where available. Traverse with Home, End and arrows.
- **Pass:** Each visible entry opens the correct destination once. There are no focus stops for missing callbacks, and no + when none are enabled.
- **Status:** TODO.

### OVF-M2-MEMBER — Member row inside Group Info
- **Setup:** View introduced peers, members, admins and the owner from accounts with different roles.
- **Steps:** Try Verify, Make admin, Dismiss admin and Remove. Cancel confirmation and repeat after a member reorder.
- **Pass:** Only permitted actions appear. Remove is red, confirmations name the intended member, and cancellation keeps the sheet and membership intact. A reordered row never acts on a different member.
- **Status:** TODO.

### OVF-M2-PEER — Nearby paired device
- **Setup:** Verified and unverified paired devices with distinct IDs. Try one- and two-column layouts.
- **Steps:** Open More, inspect details where available, copy the ID, verify pairing, cancel Unpair and try the separate Chat button.
- **Pass:** Copy yields the chosen ID. Only eligible unverified devices show Verify pairing with “Confirm 6-digit code again” in the same button. Unpair is red and separated. Only confirmation unpairs. Changing tiles never retargets an open action.
- **Status:** TODO.

### OVF-MOTION-01 — Shared control rebound and the Animations setting
- **Source:** UI-037, UI-041 and UI-079, owner request 2026-12-13.
- **Setup:** HIGH Android and desktop, then lower performance tiers. Use Settings → Appearance → Animations.
- **Steps:** In Full, press and release rows in Chats, Hub, Transfers, Nearby and Settings. Try an attachment, a reaction and a voice card. Switch tabs, open each popup and interrupt an animation. Repeat in Reduced, then in System with OS animations disabled. Change to Reduced while a control is settling.
- **Pass:** Full gives one small rebound without shifting layout, clipping text or repeating at rest. The desktop rail icon responds to selection. Menu text settles without moving the panel. Reduced and a resolved system reduction stop movement immediately. Ultra-low shows no bounce, minimal chrome retains its simpler feedback, and the Haptics switch remains independent.
- **Status:** TODO.

## 2026-12-05 — Customization port C1/C2 and chat-bar transparency (`CUST-01`, `CUST-02`, `CHROME-OS-01`, `CHROME-AND-01`)

Source: `docs/plans/CHAT-CUSTOMIZATION-PORT.md` (C1, C2), `docs/plans/CHROME-BACKDROP-BLUR.md` (D9, Q2, Q5), `ERROR-1102`. Host tests only so far; nothing below has been run on a device or an installed desktop.

### CUST-01 — Desktop Interface size (C1)
- **Setup:** Installed Windows build; a 1920 x 1080 screen at 100 % OS scale and a 1366 x 768 screen (or a window on one) at 100 % and 150 % OS scale.
- **Steps:** Settings → Appearance → Interface size: pick 75, 85, 100, 115, 125, 150 %, then "Reset to 100 %". Repeat with Ctrl+Plus (also Ctrl+Shift+= and numpad +), Ctrl+Minus and Ctrl+0, including while typing in the composer and during a call. Restart Flash. At 150 % on the 1366 x 768 screen, try to shrink the window to its minimum. At 100 % OS scale, check the minimum window is 640 x 480 (`ERROR-1102`: it used to be OS-scale times larger).
- **Pass:** Each step applies at once without a restart and survives a restart; the shortcuts step through the six sizes and stop at 75 % and 150 %; Ctrl+0 returns to 100 %; typing in the composer is unaffected; the window always fits the screen and nothing is clipped; at 150 % OS scale the minimum is about 960 x 720 physical pixels at 100 % interface size (not 1440 x 1080).
- **Status:** TODO.

### CUST-02 — Animations row on both hosts (C2)
- **Setup:** Android phone (HIGH or MEDIUM tier) and the Windows app. OS reduce-motion: Android "Remove animations" (Accessibility), Windows "Animation effects" (Settings → Accessibility → Visual effects).
- **Steps:** Settings → Appearance → Animations: System, Reduced, Full, each with the OS setting off and on; open a chat and send a message each time. Then pin Performance mode to Low.
- **Pass:** System follows the OS; Reduced removes motion; Full animates even with the OS setting on and the row shows "Your system asks for less motion; Flash is following your choice here."; on Low the row is disabled and says "Reduced by Performance mode" and nothing animates; the choice survives a restart on both hosts (same stored token `reduce_motion_override`).
- **Status:** TODO.

### CHROME-OS-01 — Windows Transparency effects off makes the chat bars solid (blur plan Q5)
- **Setup:** Windows app, Settings → Appearance → "Translucent chat bars" on, HIGH tier.
- **Steps:** Open a chat and scroll messages under the header and composer. Turn Windows Settings → Personalization → Colors → "Transparency effects" off; wait up to 5 s. Open Flash Settings. Turn Transparency effects back on.
- **Pass:** With transparency off the header and composer become solid (no tint) within about 5 s, the Flash switch shows off and disabled with "Solid while Windows transparency effects are off"; turning it back on restores the tint and the user's switch value.
- **Status:** TODO.

### CHROME-AND-01 — Android "Translucent chat bars" switch (blur plan D9)
- **Setup:** Android phone on HIGH tier with an existing install (upgrade in place).
- **Steps:** Open a chat: the bars are tinted as before. Settings → Appearance → "Translucent chat bars" off, back to the chat; then on. Restart the app. Pin Performance mode to Low.
- **Pass:** The upgrade keeps the tint (default on); off gives solid bars at once and survives a restart; on Low the row is disabled with its reason.
- **Status:** TODO.

## 2026-12-05 — Call video CPU: hardware H.264, desktop MEDIUM camera, load governor (`CALLHW-01..06`)

Source: ADR-390, `docs/audit/2026-12-04-webrtc-video-call-cpu-review.md` §3 items 1–4, 6–8, `docs/plans/CALL-HARDWARE-VIDEO.md`.
Host tests only; none of this is device-verified. Record numbers in `logs/experiments.md` (CALLLOG-03 applies).

### CALLHW-01 - Two phones negotiate H.264

- **Setup:** two Android phones on this build, same Wi-Fi, `adb logcat` on both.
- **Steps:** 1:1 video call for 60 s; open the stats panel.
- **Pass:** `session.up … features=` lists `hwv1` on both; the stats codec reads H264 on both directions; the picture is
  live both ways. A phone without an H.264 encoder still shows video (VP8 fallback).
- **Status:** TODO.

### CALLHW-02 - Phone CPU and heat before/after H.264

- **Setup:** the same two phones; one build before ADR-390 and this build.
- **Steps:** 5-minute 1:1 video call on each build; read CPU (`top -H` or Android Studio profiler) and battery temperature.
- **Pass:** lower CPU on this build, recorded as an EXP entry; no new picture freeze.
- **Status:** TODO.

### CALLHW-03 - Load governor steps down and back up

- **Setup:** Windows desktop ↔ phone 1:1 video call on a clean LAN; desktop under a synthetic CPU load (for example a
  `stress` loop on all cores) for 20 s, then idle.
- **Steps:** watch `CALL: load governor: video →` lines and the sent resolution in the stats panel.
- **Pass:** `LIGHT` after about 8 s of load, `HEAVY` 8 s later if the load stays; back up one rung after 30 s of idle each;
  audio never breaks. If 35 % / 18 % are wrong for real hardware, record the measured values and adjust.
- **Status:** TODO.

### CALLHW-04 - Desktop sends 540p24 when no tier is pinned

- **Setup:** Windows desktop with Performance mode on Automatic.
- **Steps:** 1:1 video call; read the stats panel's outgoing resolution and the desktop's CPU (CALLLOG-02 method).
- **Pass:** outgoing ≤ 960 × 540 at ≤ 24 fps; CPU lower than the pre-change build; pinning HIGH restores 1080p30.
- **Status:** TODO.

### CALLHW-05 - Preview off when the camera is off, small tiles at 15 fps

- **Setup:** Windows desktop 1:1 and group video calls.
- **Steps:** turn the camera off and on; watch `CALL_RENDER render stats` lines for the preview track.
- **Pass:** no render stats for the preview while the camera is off; the preview reports `converted≈15fps` while on; the main
  tile is unchanged; Task Manager shows lower CPU/GPU with the preview visible than the pre-change build.
- **Status:** TODO.

### CALLHW-06 - Android opens a camera mode no larger than requested

- **Setup:** Android phone, MEDIUM or LOW tier, `adb logcat`.
- **Steps:** start a video call; read the camera's opened size (`Camera2Session` / `CameraCapturer` log lines).
- **Pass:** the opened size is ≤ the requested profile size (for example 960 × 540 or smaller for MEDIUM), not 1280 × 720 or
  1920 × 1080; the picture is not stretched.
- **Status:** TODO.

## 2026-12-13 — Desktop video H3 follow-up (CALLHW-07..09)

Source for all three checks is `docs/plans/CALL-HARDWARE-VIDEO.md` §4, EXP-151 and ADR-390.
Use H3 commit `61b0836a` for the 0.19.0 baseline in CALLHW-07/08. Use the upgraded build for CALLHW-09.

### CALLHW-07 — Windows native decode

- **Setup** Windows x86_64, Flash H3 worktree with the pinned 0.19.0 native classifier, no camera needed.
- **Steps** Run `:core:calling:jvmTest --tests "*DesktopH264LoopbackTest"` via the Windows build lock. Save the two H3 stats lines.
- **Pass** Both mode 1 profiles report video/H264, at least six decoded frames each, both luma patterns match and teardown exits cleanly.
- **Status:** TODO.

### CALLHW-08 — Phone encoder to desktop decoder

- **Setup** Owner-authorized physical Android sender and 0.19.0 Linux and Windows x86_64 receivers. Use an isolated
  receive-only diagnostic peer for H.264. Production Flash still forces VP8 on desktop.
- **Steps** Send a moving target over LAN for 60 s in mode 1. Record sender model, OS, actual encoder, negotiated
  profile, receiver codec and decoder, framesDecoded at 10 and 60 s, and visible picture on each OS. Repeat with VP8 as control.
- **Pass** Both desktops receive H.264, frame counts increase and motion stays visible without black frames or NullVideoDecoder.
  The VP8 control also passes.
- **Status:** TODO.

### CALLHW-09 — Cloudflare TLS-only WebRTC relay after H4 approval

- **Setup** H4-approved 1.0.2 test clients on Linux and Windows with short-lived Cloudflare TURN credentials and a remote peer.
- **Steps** Recheck §4 against the current chain. Use only `turns:turn.cloudflare.com:443?transport=tcp`, relay-only ICE,
  normal certificate checks. Establish a media call for 60 s on each OS. Retain sanitized candidate types and byte counters only.
- **Pass** A relay candidate is selected via TLS on both hosts and media bytes increase both ways without certificate failures.
  Direct ICE, a different TURN URL or only an OpenSSL handshake does not qualify.
- **Status:** TODO.

## 2026-12-13 — Desktop H4/H5 device checks (CALLHW-10..12)

Source for these checks is ADR-404 and `docs/plans/CALL-HARDWARE-VIDEO.md` §5.

### CALLHW-10 — Verify the production VP8 fallback on Linux and Windows

- **Setup** Packaged x86_64 clients with stock 1.0.2 on GPU-capable and software-only hosts, Android and legacy peers.
- **Steps** Record the startup GPU list and HELLO features. Place and answer video calls, including mixed mesh
  and C3 encrypted SFU calls where available. Record selected codecs, increasing frame counts and visible motion.
- **Pass** Desktop omits `hwv1` even if the GPU lists H.264. Desktop sends VP8 throughout, encrypted calls decode
  correctly and Android-to-Android mesh legs still use their own mutual capability decision.
- **Status:** TODO.

### CALLHW-11 — Receive-only, camera and screen-share transitions

- **Setup** Linux and Windows desktops with a real peer, a working camera and a screen with moving text.
- **Steps** Start without a local camera track, restart ICE, add camera video, share the screen and return to
  camera. Apply CPU pressure during camera use and recover. Repeat in a second call in the same process.
- **Pass** Remote video plays before local capture. No duplicate media sections appear after restart. Screen detail
  and camera motion hints follow the source. Governor retunes preserve camera frame-rate priority and screen
  resolution priority clears when sharing stops. Audio and video still work on the next call.
- **Status:** TODO.

### CALLHW-12 — Prove GPU-only H.264 under failure before enabling it

- **Setup** A candidate native build with a verified way to exclude software H.264 encoding, supported Linux and
  Windows GPUs, capable and legacy peers. Record driver versions and use native encoder tracing.
- **Steps** Verify mutual `hwv1` and actual H.264 hardware encoding. Exhaust GPU sessions before setup and
  interrupt the GPU encoder mid-call. Repeat with a legacy peer and no GPU. Compare sustained CPU load and
  frame rate against VP8 with identical content, resolution and frame rate on the same host.
- **Pass** Successful H.264 sends use the GPU exclusively. Failed starts and mid-call losses never create a
  software H.264 encoder. Video recovers via VP8 or stops safely. Legacy and GPU-less cases use VP8.
  Record performance separately from codec eligibility.
- **Status:** TODO. Stock 1.0.2 cannot guarantee exclusivity.

## 2026-12-05 — Hub v3 "Front Page" redesign mock, owner review (`HUBV3-01..08`)

Source: `docs/ui/hub-v3-redesign.md` (Status DESIGNED — awaiting owner review), mock `design/hub-v3/index.html`. A standalone
HTML/CSS/JS design mock, **not product code, not in the Gradle build, nothing committed**. Screenshot-checked in headless Chrome
(`design/hub-v3/shots/`, zero console errors) but not yet looked at by a person. Open `design/hub-v3/index.html` directly in Chrome or
Edge (no server needed). The Compose port starts only after these checks pass. All **Status: TODO**.

### HUBV3-01 — It resonates, and it is not the current screen

- **Setup:** the mock at State = Fresh, Light, then Dark; the running app's current Hub tab (or `docs/ui/hub-workspace-renders/`) beside it.
- **Steps:** look at the phone and the desktop frames for a minute each before clicking anything.
- **Pass:** the owner says it no longer feels flat/generic and does not read as a restyle of the 2026-11-06 workspace (no segmented
  tabs, no section heading + help sentence, no status chip/chevron, no cards). Record the owner's words in the Results log.
- **Status:** TODO.

### HUBV3-02 — Same app as Chats / Nearby / Transfers, inside the real shells

- **Setup:** mock, both themes; the installed app on a phone and on Windows.
- **Steps:** compare the bottom-nav capsule, the desktop rail, colours, type and avatars against the app.
- **Pass:** Pulse teal and graphite only (no new hue), the UI-046 capsule with Hub badge, the 68dp rail with medallion and edge bar,
  round `FlashAvatar` faces in the real palette; nothing feels like a separate product.
- **Status:** TODO.

### HUBV3-03 — Simple enough ("the hub is a simple thing")

- **Steps:** on the phone frame, State = Fresh, scroll the front page once top to bottom.
- **Pass:** the first viewport shows the organisation, the Line, search, the lead announcement and the department faces; the whole page
  is at most one lead, one latest item, one faces row and three groups; nothing looks like a dashboard (no stat tiles, rings, counters).
- **Status:** TODO.

### HUBV3-04 — The Line tells every connection state

- **Steps:** switch State through Fresh, Updating, Offline · cached, Trust needs renewal, Never synced, Removed; read the legend
  section under the frames.
- **Pass:** each state is distinguishable by the words alone and by the Line alone; Trust shows the sentence with a working "Why?";
  Updating's travelling light stops with Motion = Reduced; Retry on Offline/Trust/Never plays Updating then Fresh.
- **Status:** TODO.

### HUBV3-05 — Every feature still reachable

- **Steps:** on both frames click "All news · 12", a news item, "Everyone · 42", a face, the People "Departments" action and a
  department row, "All groups · 7", the status line; switch Role = Admin.
- **Pass:** News list, reader, People with department chips, person profile (sheet on phone, detail pane on desktop), Departments,
  Groups (Yours/Other with Join/Request/Pending), Hub status all reachable in ≤ 2 taps from the front page; Admin shows "Share an update"
  and the reader's More menu; owner answers open questions 3 and 4 of the design doc (desktop person tap, department page).
- **Status:** TODO.

### HUBV3-06 — Empty and terminal states

- **Steps:** State = No announcements (Member, then Admin), Never synced, Removed, Not enrolled.
- **Pass:** No announcements keeps people and groups and shows the member/poster sentence; Never synced is one calm statement with
  Retry and a zero Hub badge; Removed shows the removal sentence and "Sign out of organisation" with a broken Line and no badge; Not
  enrolled has Transfers instead of Hub on both navs.
- **Status:** TODO.

### HUBV3-07 — Honesty and presence rules kept

- **Steps:** open Kofi (unpaired, through the server), Priya (paired, on Wi-Fi), Elin (presence withheld); open any announcement.
- **Pass:** reach sentences match `FlashHubCopy` exactly; the unpaired footer appears only for unpaired people; Elin has no dot at all
  (D2); the plain-text announcement notice is in the front-page footer, the News list and the reader.
- **Status:** TODO.

### HUBV3-08 — Open design questions answered

- **Steps:** read "Open questions for the owner" in `docs/ui/hub-v3-redesign.md` (date eyebrow, faces source, desktop person tap,
  department page, masthead curves — Chrome = Minimal shows the flat variant).
- **Pass:** each question has an owner answer recorded in the design doc; the doc's status moves to APPROVED (or the rejected parts are
  listed) before any Compose work starts.
- **Status:** PARTIAL (2026-12-05): the owner asked for the Compose port to start without answering the five questions. The port uses the mock's defaults: keep the date eyebrow; faces = your department (department heads for an administrator without one); desktop person tap opens the profile in the detail pane; a department row still opens the department page, and People has a "Departments" action; keep the curves. Answers still owed; recording them closes this test.

## 2026-12-05 - Hub v3 front page, Compose port (`HUBV3-09..16`)

Source: `docs/ui/hub-v3-redesign.md` "Implementation log", commits `9e24ba4b` and `ec5fa1bc`. Unit-tested and rendered by the desktop fixture
(`FLASH_HUB_RENDER_DIR`), not seen on a phone or an installed desktop.

### HUBV3-09 - The tab lands on the front page
- **Steps:** open the Hub tab on an enrolled phone; kill and reopen the app; rotate. Repeat on the installed desktop.
- **Pass:** the front page shows (date eyebrow, organisation name, role line, the Line, search, News / your department / groups). An install that was on a v2 segment (for example Groups) also opens on the front page; an open person or announcement is kept across rotation.
- **Status:** OBSOLETE (2026-12-06) — the v3 front page was replaced by the v4 "Badge" home (ADR-392); see `HUBV4-01..08`.

### HUBV3-10 - The Line tells the connection in every state
- **Steps:** with the phone online, pull to refresh; turn Wi-Fi off; let colleague trust come within 3 days of expiry (or use a test hub with a short lease); set the clock a day wrong; revoke the device on the console.
- **Pass:** solid teal + "Connected · updated ..."; a light travels hub -> device while "Updating..." (none with Remove animations on); dotted grey + "Offline · showing information from ..." + Retry; amber dotted with the trust or clock sentence and "Why?" even while offline; the revoked page. The words always match the Line.
- **Status:** OBSOLETE (2026-12-06) — the v3 front page was replaced by the v4 "Badge" home (ADR-392); see `HUBV4-01..08`.

### HUBV3-11 - Front page content and caps
- **Steps:** in an organisation with pinned and unpinned news, a department of 10+ colleagues and 5+ groups, read the front page as a member, then as an administrator without a department.
- **Pass:** one lead (the pinned item) and one latest item; at most 8 faces (heads first, presence dot only when known, never yourself) plus "All N"; at most 3 groups with yours first. The administrator sees "Department heads". "All news", "Everyone" and "All groups" open the lists.
- **Status:** OBSOLETE (2026-12-06) — the v3 front page was replaced by the v4 "Badge" home (ADR-392); see `HUBV4-01..08`.

### HUBV3-12 - Lists, back and reselect
- **Steps:** open each list from the front page; use the back arrow, system back, and tap the Hub tab while on a list and again on the front page.
- **Pass:** a list slides in; back returns to the front page at its scroll position; tapping Hub on a list returns to the front page, on the front page scrolls to the top. People has a "Departments" action. Search still works from the front page and from a list.
- **Status:** TODO.

### HUBV3-13 - Opening news marks it read
- **Steps:** with an unread announcement, tap the lead story.
- **Pass:** the reader opens; back on the front page the unread dot shrinks away and the tab badge drops by one.
- **Status:** OBSOLETE (2026-12-06) — the v3 front page was replaced by the v4 "Badge" home (ADR-392); see `HUBV4-01..08`.

### HUBV3-14 - Large text, RTL and screen reader
- **Steps:** font size 200 %; an RTL language; TalkBack (Android) and Narrator (Windows) over the front page.
- **Pass:** the masthead wraps to 2 lines then ellipsis, nothing overlaps, the search hint ellipsizes; in RTL the Line starts at the right and the arrows point left; the status row is read as one button ("Connected, updated ... Open hub status"), faces as "Name, head of Department", unread items say "Unread"; the Line itself is silent.
- **Status:** OBSOLETE (2026-12-06) — the v3 front page was replaced by the v4 "Badge" home (ADR-392); see `HUBV4-01..08`.

### HUBV3-15 - Minimal chrome and ultra-low UI
- **Steps:** turn on Minimal chrome, then the low-UI mode.
- **Pass:** the masthead curves disappear; everything else stays.
- **Status:** OBSOLETE (2026-12-06) — the v3 front page was replaced by the v4 "Badge" home (ADR-392); see `HUBV4-01..08`.

### HUBV3-16 - Refresh light cost
- **Steps:** on a MEDIUM-tier phone, start a refresh on the front page and watch with the GPU profiler or a frame-time overlay.
- **Pass:** no dropped-frame burst while the light travels; the infinite animation stops when "Updating..." ends.
- **Status:** OBSOLETE (2026-12-06) — the v3 front page was replaced by the v4 "Badge" home (ADR-392); see `HUBV4-01..08`.

## 2026-12-06 — Hub v4 "Badge" home and rectangular bottom nav (`HUBV4-01..08`)

Source: `docs/ui/hub-v4-badge.md`, ADR-392. Unit-tested (`FlashHubFrontMathTest`) and rendered by the desktop fixture (`FLASH_HUB_RENDER_DIR`,
`phone-front*`, `phone-front-latest[-dark]`, `phone-large-text`). The debug APK is installed in place on the V760, but the phone was locked,
so nothing has been seen on a device. Compare with `design/hub-v4-options/index.html`, option D.

### HUBV4-01 - The home matches design D
- **Steps:** on the enrolled V760 open the Hub tab in light and dark theme; put the screenshot beside option D of the mock.
- **Pass:** membership card (MEMBER OF, organisation, your avatar, name and role, dot + "Connected · updated …" + Details), the three doors with their lines, and LATEST when there are two or more announcements. Spacing, corners and type sizes match the mock; nothing else is on the page.
- **Status:** TODO.

### HUBV4-02 - The bottom nav is the slightly rectangular bar
- **Steps:** look at the bar on every tab; switch tabs quickly; reselect a tab.
- **Pass:** 64dp bar with clearly rounded (not pill) corners and a shadow, a ~72dp chip with 16dp corners behind the selected tab, teal icon and label; the chip slides with the usual squash, the reselect ring still plays; nothing on any tab is hidden behind the bar (Chats, Nearby, Settings, Hub lists).
- **Status:** TODO.

### HUBV4-03 - The status row in every connection state
- **Steps:** pull to refresh; turn Wi-Fi off; let colleague trust near expiry (or set the clock a day wrong); a never-synced device offline; revoke the device.
- **Pass:** green dot + "Connected" / "Updating…"; dimmed dot + "Offline · showing information from …" + Retry (Retry refreshes, the rest of the row opens Hub status); amber dot with the attention note and "Why?" under the card; "Not loaded yet" + Retry with the empty state; the removed page.
- **Status:** TODO.

### HUBV4-04 - The doors open the lists
- **Steps:** tap News, People, Groups and the LATEST card; use back and the Hub tab reselect.
- **Pass:** News opens the News list, People opens everyone (not filtered to your department), Groups opens Groups, LATEST opens that announcement; back and reselect return to the home.
- **Status:** TODO.

### HUBV4-05 - Door lines are true
- **Steps:** with pinned and unread news, colleagues on the same Wi-Fi and through the hub, joined and joinable groups, compare each line with its list.
- **Pass:** the pill equals the unread count; "Pinned: <title>" shows the pinned item; "N colleagues · M reachable now" excludes you and counts LAN + hub; "X joined · Y you can join" matches Groups; the faces are your department, heads first, never you.
- **Status:** TODO.

### HUBV4-06 - Large text, RTL and screen reader
- **Steps:** font size 200 %; an RTL language; TalkBack over the home.
- **Pass:** nothing overlaps or clips (the pill grows, the dot stays on the first line), lines ellipsize; in RTL the curves and the face stack mirror; each door is one button read with its line (News adds "N unread items"), the status row is read as one button ending "Open hub status".
- **Status:** TODO.

### HUBV4-07 - Minimal chrome
- **Steps:** turn on Minimal chrome, then the low-UI mode.
- **Pass:** the card curves disappear; the bottom nav loses its shadow and shows a hairline edge instead.
- **Status:** TODO.

### HUBV4-08 - Installed desktop
- **Steps:** open the Hub tab on the installed Windows desktop (wide window).
- **Pass:** the same card, doors and latest with 28dp side margins; the rail is unchanged; the reader/person panes still open beside the list.
- **Status:** TODO.

## 2026-12-06 — Hub v4 other screens (`HUBV4-09..13`)

Source: `docs/ui/hub-v4-badge.md` "Other screens", ADR-392 amendment. Rendered by the desktop fixture (`v4-*` cases, light, dark, 200 %
text). Not installed on a phone (the V760 was not connected). Compare with `design/hub-v4-screens/index.html`.

### HUBV4-09 - The lists match the mock
- **Steps:** on the enrolled V760 open News, People, Departments and Groups from the home in light and dark; put each beside screens 1, 3, 5 and 7.
- **Pass:** section labels over rounded cards with hairlines between rows, 40dp faces/tiles, filter pills, small Open/Join buttons; nothing is cut off and the last card clears the bottom bar.
- **Status:** TODO.

### HUBV4-10 - Announcement actions
- **Steps:** as an admin, long-press an announcement in News; with TalkBack use the "More actions" action; open an announcement and use Copy text, Pin/Unpin, Edit and Delete in its action card.
- **Pass:** the long press opens the same Copy / Edit / Pin / Delete sheet as before; a member sees no sheet on long press and only "Copy text" in the reader; each action works as before (pin limit note, delete confirmation, edit composer).
- **Status:** TODO.

### HUBV4-11 - Colleague, department and status sheets
- **Steps:** open a colleague on the same Wi-Fi and one through the hub; open a department and tap a head's Message and "See all N people"; open Details on the membership card.
- **Pass:** the colleague sheet shows the face, name, badges, reachability and ID card, Message and (on Wi-Fi only) Call; Message opens the chat; "See all" opens People filtered to that department; the status sheet shows the state word with its dot, four rows and Refresh.
- **Status:** TODO.

### HUBV4-12 - Search
- **Steps:** tap search in any list, type part of a colleague's name and a word from an announcement.
- **Pass:** results appear as PEOPLE, DEPARTMENTS, NEWS and GROUPS cards; "See all people" appears with more than the preview; each result opens.
- **Status:** TODO.

### HUBV4-13 - Large text and RTL on the other screens
- **Steps:** font size 200 %, then an RTL language, through every screen above.
- **Pass:** the People bar shows a building icon instead of "Departments" and the title stays readable; badges move under names; group lines wrap instead of cutting off; chevrons point the reading direction.
- **Status:** TODO.
## 2026-12-05 — First-run database open race (`DBRACE-01`, ERROR-1130)

Source: ERROR-1130, fix `9021a0f0`.

### DBRACE-01 - A fresh install opens one database, once
- **Setup:** an Android phone with Flash installed. The owner removes Flash first (uninstalling deletes its data), then installs a debug or release build that contains `9021a0f0`.
- **Steps:**
  1. Open Flash and leave it in the foreground for 2 minutes.
  2. Export the log, or `adb shell run-as com.transfer.flash cat files/logs/flash-0.log`.
  3. List `databases/` with `run-as`.
  4. Repeat once with the screen off right after the first open, so the keepalive worker is likely to run during the create.
- **Pass:**
  - No `E/CRASH`.
  - No `Database key was lost … Moved … aside` line.
  - Exactly one `Applied auto_vacuum after create`.
  - No `flash.db.unrecoverable-*` file.
  - A second launch logs `Configured SQLite pragmas` with no quarantine.
- **Status:** TODO.

## 2026-12-05 — Desktop pairing prompt and rename flip (`DPAIR-01`, `DNAME-FLIP-01`; ERROR-1131/1132)

### DPAIR-01 - A pairing request reaches the desktop's Nearby
- **Setup:** desktop built from `899c6f72` or later, started fresh; a phone that is not paired with it.
- **Steps:**
  1. On the desktop, open Nearby before the engine finishes starting.
  2. On the phone, tap the desktop and Pair.
  3. Read `~/.flash/desktop.log`.
  4. Also open Transfers and the Hub tab (if enrolled).
- **Pass:**
  - The desktop shows the pairing prompt with the same code as the phone.
  - The log has `[shell] Nearby screen state: requestPresent=true … reqCode=<code>` while the engine reports `AwaitingLocalDecision` or `RequestReceived`.
  - After pairing, `trusted=[…]` lists the phone.
  - Transfers lists live transfers, and Hub status is not stuck.
- **Status:** TODO.

### DNAME-FLIP-01 - A renamed phone keeps its new name on the desktop
- **Setup:** desktop built from `a2096971` or later; a phone visible in its Nearby.
- **Steps:**
  1. Rename the phone in Settings.
  2. Watch the desktop's Nearby row for 3 minutes.
  3. With the phone on adb, check whether the old instance is still advertised (for example the desktop log's `Peer capabilities … name=Flash <old>` lines after the rename, or `adb shell dumpsys servicediscovery` where available).
- **Pass:**
  - The row changes to the new name within ~10 s and never shows the old one again.
  - `Discovered endpoints` lines only carry the new name.
  - Step 3 records whether the phone still answers for the old instance; if it does, open a phone-side ERROR.
- **Status:** TODO.

## 2026-12-05 — Test Hub delegation expired; fresh invites said "already used" (`HUBDLG-01..02`, ERROR-1136)

### HUBDLG-01 - Renew the test Hub's delegation and enrol the phone
- **Setup:** `myserver` test Hub; organisation root key; a server build containing the ERROR-1136 fix (or `0956d26d` for the renewal alone).
- **Steps:**
  1. Run `keytool issue-delegation` with a serial higher than 1 for the Hub's existing public key.
  2. Copy the result to `~/flash-hub/data/delegation.cert` and restart `flash-hub-hub-1`.
  3. Check that `/health/detail` reports `delegationDaysRemaining` > 14.
  4. Create a new invite and enrol the V760.
  5. Restart both desktops (`adb2d87d`, `f2229c17`).
- **Pass:**
  - The phone enrols, or fails with a reason other than "already used". If it is still "already used", the device id is ACTIVE with another key (DEVICE_CONFLICT): unenrol it in the console and retry.
  - The Hub log has no new `ERR_EXPIRED` rejections for the desktops after they renew or re-enrol.
- **Status:** TODO.

### HUBDLG-02 - A Hub that cannot sign says so
- **Setup:** a Hub with the ERROR-1136 fix whose delegation has expired (an isolated Hub with a 1-day delegation and the clock moved forward, or before step 2 of `HUBDLG-01`).
- **Steps:** enrol a phone with a fresh invite.
- **Pass:**
  - The phone says "The hub had a problem. Try again in a little while.", not "This link was already used".
  - The audit log has `device.enroll.refused reason=hub-cannot-issue`.
- **Status:** TODO.

## 2026-12-05 — Hub group shown as "Unknown device" (`HGUNK-01..06`, ERROR-1103)

Source: `docs/audit/2026-12-05-hub-group-unknown-device.md` §7, ERROR-1103.

### HGUNK-01 - Which failure was it (no code change)
- **Steps:** on the device where the group showed "Unknown device", report two things. First, whether the row is still a group (members sheet, group header) or looks like a 1:1 chat. Second, the group's exact console name (`test`, `Test`, other). If that device is the desktop, export its log.
- **Pass:** the root cause is labelled proven: path A (title overwritten) or path B (direct row).
- **Status:** OBSOLETE (owner, 2026-12-05): both paths are fixed (`10388841`), so which one occurred no longer matters. `HGUNK-02..04/06` verify the fixes.

### HGUNK-02 - Group title survives send, call and file (after fix 1)
- **Steps:** create a console group named exactly `test` with two members; send text, place a call, send a file.
- **Pass:** the title stays `test` on Android and desktop.
- **Status:** TODO.

### HGUNK-03 - A deleted hub group chat comes back as the group (after fix 2)
- **Steps:** delete the hub group chat on the phone; open the group from the Hub tab; send a text.
- **Pass:** the chat reappears as the group (`conv.group.restored from=missing`), the members receive the message (`group.msg.out recipients>=1`), and no direct row exists.
- **Status:** TODO.

### HGUNK-04 - Damaged rows are repaired by sync (after fix 3)
- **Steps:** install over a build that has a damaged row, then sync.
- **Pass:** the row is the named group again, with its history, pin and mute (`org.roster.title reason=direct` or `reason=placeholder`).
- **Status:** TODO.

### HGUNK-05 - No roster offer dropped at cold start (after the startup-race fix)
- **Steps:** cold-start the phone with a colleague's session coming up at once.
- **Pass:** no `org.roster.offer.drop reason=not_org_peer` line, or a later adoption.
- **Status:** TODO.

### HGUNK-06 - A console rename reaches both hosts
- **Steps:** rename the group in the console.
- **Pass:** both hosts show the new name after the next sync (`org.roster.title reason=rename`). A group renamed locally on the LAN keeps its local name.
- **Status:** TODO.

## 2026-12-05 — Transfer notification lifecycle review (`XFERNOTE-01..04`)

### XFERNOTE-01 — Android releases the progress card after a fast transfer or a failed finalization

- **Setup:** a phone and a paired peer on fast Wi-Fi. Use files that produce rapid percentage updates and a large file that takes time to verify.
- **Steps:** perform direct and three-device swarm receives with Flash backgrounded. Observe the shade at 100% and compare with the Transfers row. Repeat with a destination that becomes unwritable during finalization. If the card and row diverge, record both and check system logcat for `NotificationService` `Package enqueue rate` or `Shedding` entries for Flash.
- **Pass:** a slow integrity check shows indeterminate progress. Every terminal row leaves no ongoing card. A live completion shown in the shade dismisses after approximately 15 seconds. A failed finalization leaves an actionable failure or the corresponding failed row.
- **Source:** ERROR-1108, finding 1. Extends `FINISH-01` and `NOTIF-01`.
- **Status:** TODO

### XFERNOTE-02 — Android restores swarm history silently

- **Setup:** Android with one completed and one failed swarm receive in history. Keep a separate resumable transfer or incoming offer for comparison.
- **Steps:** dismiss the terminal cards. Cold-launch Flash, restart the app process again, and reconnect a peer. If a progress card reappears, record its title and the associated row state, and whether it was tapped before returning.
- **Pass:** historical terminal results stay silent. A genuinely active or resumed transfer can show progress, and a separate pending offer stays actionable. A fresh transfer that completes while backgrounded shows at most one result.
- **Source:** ERROR-1108, finding 3. Extends `NOTIF-02`.
- **Status:** TODO

### XFERNOTE-03 — Swarm availability and receiver progress agree on Android and Windows

- **Setup:** one sender, one Android receiver and one Windows receiver in a swarm-enabled group. Leave one member offline at the start.
- **Steps:** publish the file, start the first download, bring the other member online and let it obtain pieces from peers. Leave the sender idle after peers collectively have all pieces. Check the originating file again when its retention ends. Cancel a separate origin share and a separate receiver download.
- **Pass:** origin uses sharing and availability with member progress and no byte-completion bar or idle ongoing transfer card. Finished receivers enter History and can open the file while serving. Waiting receivers show the specific reason. Cancelling at the origin requires in-app confirmation. Cancelling a receive only stops that device.
- **Source:** ERROR-1108, findings 2 and 5. Proposed behavior in the transfer notification review.
- **Status:** TODO

### XFERNOTE-04 — Windows shows live results without replay on focus changes

- **Setup:** Windows running Flash and an Android peer, with notifications enabled.
- **Steps:** complete or fail a direct and swarm receive while the window is focused. Minimize at 5 seconds and after 60 seconds on separate runs. Repeat with the window already minimized at completion. Inspect the swarm toast label and open the completed file.
- **Pass:** changing focus does not resurrect a suppressed result. A background result appears once with the correct group context where applicable. Any verification card clears at terminal state.
- **Source:** ERROR-1108, finding 4. Proposed replacement for the replay expectation of `NOTIF-04` if adopted.
- **Status:** TODO

## 2026-12-05 — Android 2.3.2 field log review (`FLOG-01..07`)

### FLOG-01 — LAN WebSocket stall, disconnect and recovery during sends

- **Setup:** Infinix X6882B on Android 14, a paired phone or Windows peer, a large file and a way to record both endpoints.
- **Steps:** Run one direct send and three concurrent sends. Repeat with a brief Wi-Fi interruption and with the receiver temporarily unable to read frames. Record the selected file path, socket closes, queue stalls, ACK progress, the matching Transfers row and the result after retry.
- **Pass:** A paused or interrupted send resumes valid coverage or displays a precise, actionable failure. It never stays in progress after a terminal result. Each completed file passes verification and the record identifies a stalled writer separately from a session close.
- **Source:** ERROR-1109. Combine with `XFERNOTE-01` for the Android shade and system notification log.
- **Status:** TODO

### FLOG-02 — Installed Android app verifies the sending source before resuming

- **Setup:** Android Flash with SAF and app-private file sources, a paired peer and a persisted partially confirmed transfer.
- **Steps:** Repeat via the ordinary chat file entry point with an unchanged seekable file, a changed file, a provider with missing metadata, and a legacy row that has confirmed chunks and no source identity.
- **Pass:** The unchanged source resumes and verifies, and can use positional reads when supported. A changed source or unverified confirmed legacy prefix is refused with the corresponding explanation, leaving any intact peer files alone.
- **Source:** ERROR-1110, ADR-352.
- **Status:** TODO

### FLOG-03 — LAN retries, handshake admission and hotspot rebind

- **Setup:** Infinix phone plus the affected peer, with log capture on both. Exercise normal Wi-Fi, hotspot and off-LAN remembered peers.
- **Steps:** Turn the screen off and on, switch interfaces, and reconnect a peer after the link returns. Capture exact dial results, route reason, multicast errors, port choice, and the time to a usable session.
- **Pass:** The two sides recover without a sustained repeat-dial or handshake-rejection burst. Stale address failures are visible without crowding usable routes, and a failed multicast binding recovers when the interface becomes available.
- **Source:** ERROR-1111.
- **Status:** TODO

### FLOG-04 — Distinguish Android engine restarts from process exits

- **Setup:** Android 14 Infinix with Android system logs and process exit history available. Repeat with background listening enabled and disabled.
- **Steps:** Observe an hour of screen-off idle with empty queues and repeat with pending items. Include an active transfer and one window where the app takes ownership during keepalive execution. Compare process timestamps, worker/service ownership, port binds, and session closes.
- **Pass:** Every engine start and stop has an attributable owner or exit reason. Idle work releases its resources and active transfer/session work is preserved through ownership changes.
- **Source:** ERROR-1112.
- **Status:** TODO

### FLOG-05 — A hot battery and a transient OS thermal state converge

- **Setup:** Infinix Android 14, with OS and battery thermal readings observable during an ordinary call or transfer.
- **Steps:** Observe the readings during warm use and cooling. Record when the OS reports `NONE` while the battery is still at or above the app's 45 °C threshold, and when the battery genuinely cools.
- **Pass:** The app maintains the relevant thermal protection while a source still calls for it. The final state recovers after the intended cooling/dwell period, with no rapid alternation sent to call or swarm policy.
- **Source:** ERROR-1113. Existing `CALLLOG-05` separately covers the A/V diagnostic units.
- **Status:** TODO

### FLOG-06 — Hub presence and directory sync recover after an outage

- **Setup:** Enrolled Android and peer on a test Hub, with client and server logs and a controlled network interruption.
- **Steps:** Interrupt the phone's Hub access while a message is queued and resume it. Correlate reachability, sync, cached presence, and the server's held and expired acknowledgements with recipient delivery.
- **Pass:** Failed presence reads remain distinguishable from an empty online roster. Restoration refreshes without a manual restart, and the user-visible result agrees with the Hub's documented delivery or expiry outcome.
- **Source:** ERROR-1115. `HGUNK-05` separately covers trust-gated roster offers during startup.
- **Status:** TODO

### FLOG-07 — Export keeps the actionable events in idle and transfer runs

- **Setup:** Android 14 on Wi-Fi with Hub enrollment and one planned transfer, using the app export plus system logcat for comparison.
- **Steps:** Idle for an hour, perform and complete a transfer, then export during the matching notification window. Count DB-gap and presence repeats and find the exact transfer start, terminal state and post/cancel evidence by ID.
- **Pass:** Routine diagnostics are bounded, callback gaps are clearly labeled, and repeat traffic leaves the transfer failure or terminal state visible. The Android system log can be correlated with the app evidence for `XFERNOTE-01/02`.
- **Source:** ERROR-1114 and ERROR-1108.
- **Status:** TODO

## 2026-12-05 — Ordinary-use module bounty (`UXB-01..09`)

### UXB-01 — First-time send works without an organization account

- **Setup:** two fresh personal installs on Android and Windows, both with a generic device name. Home Wi-Fi and a guest network are available.
- **Steps:** find the other device from Nearby, verify the code on both screens, and send a small photo. Repeat after closing the peer and on guest Wi-Fi with device isolation.
- **Pass:** the user can tell which device is theirs, identify the intended peer, compare the code and see a clear reason and next action when it cannot connect. Personal transfers need no Hub enrollment.
- **Source:** [Module bounty](../audit/2026-12-05-module-bug-bounty.md). Complements `FLOG-03`.
- **Status:** TODO

### UXB-02 — Android shares bind text and files to the selected chat

- **Setup:** two synthetic peer chats A and B. Supply a multipart Android share with a non-sensitive note and an attachment whose provider can block while Flash prepares it.
- **Steps:** choose A, switch to B during preparation, then let the provider continue. Repeat while closing the chat, and retry through pair-then-send.
- **Pass:** A alone gets the files and note. B receives nothing. Closing a chat has no effect on the selected recipient.
- **Source:** ERROR-1116.
- **Status:** TODO

### UXB-03 — Android explains which selected files failed

- **Setup:** one openable item, one empty item and one item whose provider has revoked access. A controlled peer is paired.
- **Steps:** share the set through Android Share and repeat through Nearby's file picker. Repeat with all three files unusable.
- **Pass:** the receipt separates accepted or queued items from failed ones and gives the actual reason for each failed item. The user can tell how to retry without resending an item already accepted.
- **Source:** ERROR-1117.
- **Status:** TODO

### UXB-04 — Transfers stays useful after locking, reconnecting and enrolling

- **Setup:** Android and Windows, a large direct send and an enrolled-device layout on one host.
- **Steps:** start a send, background and lock the phone, briefly disconnect Wi-Fi, and recover. Find Transfers on the enrolled host from Chats. Observe the end state in the chat bubble, Transfers and notification.
- **Pass:** the user can find Transfers, tell what the peer needs to do, and understand progress, waiting, verification and completion. The active card clears when the row goes terminal.
- **Source:** [Module bounty](../audit/2026-12-05-module-bug-bounty.md), `FLOG-01`, `XFERNOTE-01/03`.
- **Status:** TODO

### UXB-05 — Cleared direct, swarm and Hub history stays cleared

- **Setup:** completed receives on direct LAN, group swarm and Hub routes. Keep another transfer active.
- **Steps:** clear History, reopen Flash after process restart, reconnect a group device, and inspect the received files and original chat messages.
- **Pass:** cleared history stays hidden, the active row stays visible, and the already-received files and group availability are preserved.
- **Source:** ERROR-1118.
- **Status:** TODO

### UXB-06 — Windows partial cleanup keeps locked files accountable

- **Setup:** use an isolated custom save folder. Receive two synthetic files, hold one with a Windows viewer that disallows deletion, and place a separate unrelated test file in the folder.
- **Steps:** clear received files, check the storage total, close the viewer, and retry.
- **Pass:** Flash reports the remaining locked file and continues counting it until the retry succeeds. The unrelated file is unaffected and a missing-file action explains what changed.
- **Source:** ERROR-1119.
- **Status:** TODO

### UXB-07 — Transfers presents honest integrity and missing-file states

- **Setup:** paired peers with normal verified completion and a build/fixture that omits the whole-file digest. Prepare a completed document in Windows Downloads.
- **Steps:** compare the chat and Transfers rows on both hosts after both transfer types. Move the Windows document and try to open it from chat, Transfers and a completion toast.
- **Pass:** only the verified completion receives Verified. Each surface explains that a moved or removed file is unavailable and preserves the history row until the user chooses to clear it.
- **Source:** ERROR-834 and ERROR-1121.
- **Status:** TODO

### UXB-08 — Everyday actions remain available at large text and without a mic grant

- **Setup:** Android at 200% font size with TalkBack and microphone denied, and Windows with keyboard/Narrator in a narrow window.
- **Steps:** find a device, accept and open a file, then try a call and PTT. Recover via the permission or call action. Exercise keyboard focus and an unconfigured radio.
- **Pass:** file actions stay available, focus reaches each essential control, and call/PTT explain the required permission. The optional radio does not interrupt personal file sending.
- **Source:** [Module bounty](../audit/2026-12-05-module-bug-bounty.md).
- **Status:** TODO

### UXB-09 — Real desktop calls supplement a repaired vendored-native test gate

- **Setup:** Windows with default and Bluetooth audio endpoints, Android peer, and the full WebRTC JVM regression suite.
- **Steps:** make the native JVM data-channel/peer-connection tests enter their assertions, then place a 1:1 call. Change the selected audio device and enable/disable the camera.
- **Pass:** native test setup succeeds without requiring interactive hardware for signaling-only tests. Callers can hear and see each other and recover from a device change. Track camera behavior separately from the fixture regression.
- **Source:** ERROR-1120.
- **Status:** TODO

## 2026-12-05 — Group and offline sync (`GSO-01..09`)

See the [group and offline sync review](../audit/2026-12-05-group-and-offline-sync-review.md). Use disposable group data and capture both endpoints. The deployed Hub checks use an isolated test organization.

### GSO-01 — Same Wi-Fi without internet, then everyone offline

- **Steps:** Pair Android and Windows, join a signed group, then disable the router's upstream internet while keeping the LAN. Exchange messages and request missing history in both directions. Close the history holder, try again, reopen the holder, and check the receiver.
- **Pass:** Catch-up works on the LAN. When no holder is available, the UI says it is waiting, then completes after a holder reconnects. A paired device outside the group does not receive a history request.
- **Source:** ERROR-1128/1129. **Status:** TODO.

### GSO-02 — Failed local attempts preserve earlier missing messages

- **Steps:** Give the requester a recent message and leave an older eligible hole. Make at least three requests while the holder has no live session. Then reconnect and capture the first handed-off cursor and resulting history.
- **Pass:** The first request starts early enough to recover the hole. A later page or restart keeps it visible exactly once.
- **Source:** ERROR-1122, ERROR-126. **Status:** TODO.

### GSO-03 — A holder disconnects mid-page or loses its final marker

- **Steps:** Use three current devices with complementary history. Interrupt the first holder after some rows or before the last marker. Keep a second holder connected. Repeat during Android idle/wake and Windows sleep/wake with more than 500 eligible rows.
- **Pass:** The watermark stops at the last complete page. The requester retries from it or tries the second eligible holder, and never claims the missing history is complete.
- **Source:** ERROR-1123. **Status:** TODO.

### GSO-04 — Delete for everyone while a current member is offline

- **Steps:** Let both devices store an original synthetic message. Take one device fully offline, delete the message for everyone on the author, and send a later control message before bringing the offline device back. Repeat with an eligible Hub queue and with late original delivery.
- **Pass:** The delete and later control converge once the member reconnects. An original delivered late stays deleted and a separate locally deleted message remains local only.
- **Source:** ERROR-1124. **Status:** TODO.

### GSO-05 — Deferred choice uses the join boundary

- **Steps:** Join while temporarily disconnected from one holder and leave the history card open. Send one message before membership, one after membership but before the new user taps **Not now**, and one afterward. Reconnect the holder.
- **Pass:** The pre-membership message and file offer stay excluded by the choice. Both authorized post-join messages catch up. An explicit wider choice observes the group ceiling.
- **Source:** ERROR-1125. **Status:** TODO.

### GSO-06 — An authoritative Hub removal reaches chat after a restart

- **Steps:** Add a device to a Hub group, sync, close Flash, remove the device in the test console and reopen. Repeat with another valid group omitted only because the roster response is truncated and with an expired offline roster.
- **Pass:** After a complete sync, the removed group presents past history without active membership or working send controls. A truncated or failed result preserves last-known state, and an expired roster does not grant access.
- **Source:** ERROR-1126, `SRVHUB-14`, `HGUNK-05`. **Status:** TODO.

### GSO-07 — A Hub rename while both hosts are closed reaches Chats

- **Steps:** Save the current Hub group name and a pinned or muted row on Android and Windows. Close Flash, rename the group in the Hub, then reopen. Repeat with a Hub-linked chat that has a local name override.
- **Pass:** The Hub-managed chat renders the new title everywhere and keeps its history and preferences. The intentional local name stays intact.
- **Source:** ERROR-1127, `HGUNK-06`. **Status:** TODO.

### GSO-08 — Hub mailbox replay is clear without a LAN holder

- **Steps:** Put the sender and an existing offline group member on separate networks. Send while the Hub is reachable, then reconnect the member. Add a new member after the send and repeat with a missing epoch key and an expired queued row.
- **Pass:** Eligible queued messages reach the existing member once. Waiting for a key stays distinguishable from expiry. The new member sees that earlier history needs a reachable holder when only the Hub is connected.
- **Source:** [Group review](../audit/2026-12-05-group-and-offline-sync-review.md), ERROR-1128. **Status:** TODO.

### GSO-09 — Catch-up separates file offers from downloaded bytes

- **Steps:** Miss a photo, voice note and document, with one file's last copy on a member that goes offline. Catch up, open the offers and try again with the serving device online. Repeat with the media expired and with a holder on an older Flash build.
- **Pass:** Catch-up shows the available messages and offers within policy. A file with no viable source never looks downloaded. The app explains what can resume and which item requires a fresh share.
- **Source:** [Group review](../audit/2026-12-05-group-and-offline-sync-review.md), `GSY-08/09`. **Status:** TODO.

## 2026-12-07 — Master roadmap: encode once, master server, Cloudflare (PLANNED — nothing built)

Every test below is owed by a phase that does not exist yet. **Every server-side test runs on the test server before any formal deployment (D-16).** What "done" means: [`IMPLEMENTER-EXPECTATIONS.md`](../plans/IMPLEMENTER-EXPECTATIONS.md). The phase writes the full setup and log lines into the test when it is
built. Roadmap: [`FLASH-MASTER-ROADMAP.md`](../plans/FLASH-MASTER-ROADMAP.md). **Status of every item: TODO (not runnable until its phase exists).**

### Stream E — shared video encoder ([ENCODE-ONCE-PLAN](../plans/ENCODE-ONCE-PLAN.md))

| ID | Phase | Check | Pass |
|---|---|---|---|
| SHENC-01 | E0 | Baseline S1 (3 phones + desktop, 10 min ×3) and S2 (1:1) with `tools/call-bench/sample.ps1` on the V760 and Infinix | EXP-148 written with encoder count, median/p95 CPU, thermal and battery per run |
| SHENC-02 | E2 | Flag on, S1 once on the V760 | `call.sharedenc event=stats` with deliveries/encodes ≈ legs; video on every tile |
| SHENC-03 | E2 | Flag on, S2 once | No regression in picture or CPU you can see; no `leg.detach` |
| SHENC-04 | E2 | Flag on, one member joins late and one leaves | The late joiner gets video within 2 s (`event=key reason=join`); no green blocks |
| SHENC-05 | E2 | Flag on, mixed H.264/VP8 peers (desktop in the call) | Desktop legs use their own encoder (`event=group.open` per key); everyone sees video |
| SHENC-06 | E3 | S1 ×3 against EXP-148 | One camera encoder in `dumpsys media.codec`; median CPU ≥ 15 % lower; EXP-149 |
| SHENC-07 | E3 | Visual and keyframe load | Receivers' `pliCount`/`firCount` ≤ baseline + 20 %; owner sees no smearing |
| SHENC-08 | E3 | 20 join/leave cycles in one call | No leaked encoder after the call; no crash |
| SHENC-09 | E4 | Screen share during a group call with sharing on | The share is a separate group with `size=` of the share; the camera group is unaffected |
| SHENC-10 | E4 | Default on after a fresh install, then turn it off in Settings | On by default; an explicit off survives restart and the probe then shows no groups |

### Stream M — master server ([MASTER-MULTITENANT-PLAN](../plans/MASTER-MULTITENANT-PLAN.md))

| ID | Phase | Check | Pass |
|---|---|---|---|
| PGSQL-01 | M1 | Standalone hub on Postgres via Docker compose on the test server (steps: `tools/hub-test-server/README.md` "Moving to PostgreSQL") | Health OK; enrol, chat relay, announcements and files work. Status: PARTIAL 2026-12-07 — the test hub runs on Postgres. The container is healthy, `/api/v1/hub` returns 200 through the tunnel and the serverId is unchanged. `/health` says `degraded` only because of old queued mail. 2026-12-08: the owner reported "it's working". The log shows member relay sessions registering all night (one live at 05:34 UTC), and there are no errors except a client-side `INVALID_FIELD id` frame reject and pre-Hello disconnects (`ERR_PROTOCOL`, neither touched by M1). A new enrolment and a hub file transfer have not been shown yet. |
| PGSQL-02 | M1 | `migrate-from-sqlite` on a copy of the test Hub's `flash-hub.db` | Row counts match per table (the command prints them, exit 0); enrolled devices reconnect without re-enrolling; record the run time. Status: PARTIAL 2026-12-07 — run on the live test hub's file, after a clean stop, with build `97efcb32`. It copied 39 tables and 141,966 rows, all counts equal, exit 0, 9 s. Backup: `~/flash-hub/deployments/pre-m1-20261207T203325Z`. **PASS 2026-12-08:** the owner's device reconnected without re-enrolling ("it's working"), and the relay sessions are in the hub log. |
| PGSQL-03 | M1 | Announcement search on Postgres, in the app | Prefix and multi-word search find the same items as before; "cafe" finds "café"; a host name part ("org") finds "example.org". Status: TODO |
| PGSQL-04 | M1 | `pg_dump -Fc` backup and restore onto a fresh database | The hub starts on the restored database with the same devices. **PASS 2026-12-08** on `myserver`, build `97efcb32`. `pg_dump -Fc` of the live database was 18 MB in 2 s. `pg_restore --exit-on-error` into a fresh `flash_restore` took 2 s. All 41 tables had equal row counts. The generated search column and `flash_search_fold` survived the restore. A throwaway hub was started on the restored database with a copy of `data/` and no published ports. It answered `/api/v1/hub` with the same serverId and the same 31 queued messages. The scratch database and container were then removed. |
| MTEN-01 | M2 | Standalone hub at `/` after M2 | Every existing invite and App Link still opens Flash. Status: TODO (code built 2026-12-08, host-verified: `BasePathTest`, `HubBasePathTest`) |
| MTEN-02 | M2 | Hub at `/o/acme` behind a test proxy | Enrol, relay and console work; the console's API calls use `/o/acme/console/api/v1`; the console cookie is `__Secure-flash_admin_acme` with `Path=/o/acme/console/`. Status: TODO (code built 2026-12-08, host-verified with an in-process proxy only) |
| MTEN-03 | M2 | An enrol invite for the `/o/acme` hub on Android: the link is `https://<master>/invite/enroll#...` (root path; the slug is inside the fragment's `server=` URL, MASTER-MULTITENANT-PLAN §6.2) | Opens Flash, not the browser (after App Links verification), and enrols into `/o/acme`. Status: TODO (code built 2026-12-08, host-verified) |
| SRVMOD-01 | M2b | Rebuild the hub from the split modules and redeploy it on the test server (after a backup) | `/health` OK; an existing device reconnects without re-enrolling; a new device enrols; the test count before and after the split is equal. Status: **PARTIAL 2026-12-08** on `myserver`, build `69cd76ea`. The backup is in `~/flash-hub/deployments/pre-m2b-20261208T133952Z/` (compose, `up.sh`, `.env`, `app/`, `data/` and an 18.8 MB `pg_dump -Fc`), plus `app.prev` and `data.bak` from `deploy.ps1`. Only the `hub` service was recreated, so the tunnel is unchanged. Results: `/health` ok; same serverId `B674836F…776F`; Postgres reachable (0 ms); 62 jars, and the nine `server*` jars are byte-identical to the local build; an enrolled member re-registered its relay session 34 s after the start with its existing certificate; the console (`/admin/` and its `ui/` assets on 8444) and the enrol and invite assets answer 200. No test was lost: 820 before, 835 after (15 new). Owed: a NEW device enrols. Earlier note: (code built 2026-12-08 on `feature/master-server`, M2b-0..M2b-9; host: `:server:test` 835/0 = 820 before + 15 new tests, Node 102/0, `:server:installDist` builds and `bin/server help` / `keytool init-root` run locally). Steps: back up as in `logs/handoff.md`, deploy with `tools/hub-test-server/deploy.ps1` (unchanged), check that `lib/` holds the nine `server*-2.3.0-beta.1.jar` files, then the checks above. |
| MTEN-04 | M3 | `master-init`, `master-admin-add` (TOTP), `serve-master` | Master console login needs the code; wrong code locks after 5 tries. Status: PARTIAL (2026-12-09, `myserver`, build `89f1f1ac`: `master-init`, `master-admin-add` with a TOTP code, and `serve-master` worked; the console sign-in with password and code passed in `smoke.py`. The 5-wrong-codes lockout was not tried on the server, so the only administrator would not be locked out; it is host-verified by `MasterAuthTest`.) |
| MTEN-05 | M3 | Create two organisations | Both `active`; setup links shown once; delegation files present. Status: PASS (2026-12-09, `myserver`, build `89f1f1ac`: `alpha-test` and `beta-test` created through the console API, both `active`. The setup code was answered once and stored on the server only. `data/orgs/{1,2}/` hold `delegation.cert`, the hub identity and `data.key`. Both came back after the master was recreated.) |
| MTEN-06 | M3 | Enrol one phone in each through the front door | Both chat within their org; neither sees the other's directory. Status: TODO (code built 2026-12-08 on `feature/master-server`, M3; host-verified by `MasterTwoOrganisationsE2eTest` with in-process `E2eDevice`s, no phone) |
| MTEN-07 | M3 | Suspend one org | Its devices get "This organisation is suspended."; the other org is unaffected. Status: PARTIAL (2026-12-09, `myserver`, build `89f1f1ac`: suspending `alpha-test` made `/o/alpha-test/...` answer 403 with the sentence through the public tunnel, `beta-test` kept answering 200, and after Resume `alpha-test` answered 200. No device was enrolled, so "its devices get the sentence" is still owed, with MTEN-06.) |
| MTEN-08 | M3 | Kill one tenant's database connection | That org answers 503; others keep working; Restart recovers it. Status: PASS (2026-12-10, `myserver`, build `c645359f`, `checks.py`: ending `flash_org_1`'s connections, the hub read its database again by itself; with the role at `NOLOGIN`, Restart answered 409 "alpha-test isn't running: …" and `/o/alpha-test/` 503 "This organisation is temporarily unavailable." while `beta-test` kept answering; with `LOGIN` back, Restart recovered it. Host-verified by `FrontDoorTest`.) |
| MTEN-09 | M3 | Tenant A's database role tries to connect to tenant B's database | Refused. Status: PASS (2026-12-09, `myserver` `postgres:18-alpine`: `flash_org_1 -> flash_org_2` and `flash_org_2 -> flash_org_1` were refused with `permission denied for database`, and each role connected to its own database. The check found ERROR-1139: a tenant role could connect to `flash_master` (not read it). Fixed and re-checked: refused on `flash_master` and `postgres` too.) |
| MTEN-16 | M3 | Open the master console over an SSH tunnel (`ssh -L 8444:127.0.0.1:<adminBindPort> myserver`, then `http://127.0.0.1:8444/master/`) in current Chrome and Firefox | Sign-in works and stays signed in across a reload: the browser keeps the `__Host-flash_master` cookie (`Secure`) on `http://127.0.0.1`. If it does not, record the browser and version as an ERROR and revisit ADR-401 decision 8. Status: TODO (code built 2026-12-08, M3; the test host speaks http and its client drops `Secure` cookies, so only a real browser can check this) |
| MTEN-17 | M3 | From outside the server, request `https://<master>/master/`, `/master/api/v1/orgs`, `/o/<slug>/metrics`, `/o/<slug>/health/detail` and `/o/<slug>/admin/` | Every one answers 404; the console is reachable only through the tunnel. Status: PASS (2026-12-09, from the developer PC through the quick tunnel: `/master/`, `/master/api/v1/orgs`, `/o/alpha-test/metrics`, `/o/alpha-test/health/detail`, `/o/alpha-test/admin/` and `/o/beta-test/admin/` all answered 404, while `/o/alpha-test/api/v1/hub` answered 200.) |
| MTEN-10 | M8 | Test deployment end to end with the owner (V760, Infinix, Windows) | List, request, accept, message, call across two orgs Status: PARTIAL (2026-12-10: owner reported chat and invite working between the Infinix and the V760 inside one master organisation ("Soko aerial"); a call and a second organisation were not reported, so those halves stay owed) |
| MTEN-11 | M8 | Delegation renewal with `master-debug-renew --data <dir> --org <slug>` on a server built with `-PflashServerDebugCommands=true` | New serial; the tenant hub logs the new delegation without a restart; devices stay connected. Status: PARTIAL (2026-12-10, `myserver`, build `c645359f` with the property: `alpha-test` renewed to serial 2, exit 0, audit row by `debug-cli`; the running hub logged `Hub delegation #2 REPLACED` 36 s later without a restart. Host-verified: `DelegationRenewerTest`, `MasterCliTest`; a build without the property refuses, exit 2. Owed: an enrolled device stays connected through it, with the owner.) |
| MTEN-12 | M8 | Master restart | Every tenant comes back; devices reconnect without user action. Status: PARTIAL (2026-12-10, `myserver`, build `c645359f`: `docker compose restart master` -> healthy, both organisations `master.tenant.start … result=running` and answering through the tunnel; `alpha-test` kept its renewed delegation (serial 2). Owed: enrolled devices reconnect without user action, with the owner.) |
| MTEN-13 | M8 | Restore drill from the backup runbook on a fresh machine | All orgs come back with the KEK file; without it, startup refuses . Status: PARTIAL (2026-12-10, `myserver`, `restore-drill.sh` on `backups/20261210T055233Z` into the separate project `flash-master-drill`: both organisations answered; without `master.kek` the master refused with `/data/master.kek is missing`, exit 1; drill removed; a second drill on `backups/20261210T061245Z` passed the same way. Not met: a fresh machine, none available.) |
| MTEN-14 | M8 | 50-tenant load test (`-PincludeLoad`) | Numbers recorded as an EXP; the owner decides whether it fits. Status: PARTIAL (2026-12-10, development PC, `MasterLoadTest` with `-Xmx768m`: 50 organisations, 284 threads, 49 MiB heap used; hub info p95 24.7 ms at 20 req/s; 200 devices connected in 63 s; EXP-150. Owed: the same run on the owner's server, where RSS is measured too.) |
| MTEN-15 | M9 | Production domain: `adb shell pm get-app-links com.transfer.flash` | Master host `verified`; invite links open the app |
| MDIR-01 | M4 | Org list with each combination of the two switches | Listed only when both are on. Status: PARTIAL (2026-12-09, `myserver`, build `f95abf3d`: all four combinations checked live through the tunnel with `smoke.py`; `beta-test` answered 200 only with both on, and its entry verified with `openssl` under `master-listing.pub`. The organisation's own switch was set in the database for that check, because no tenant administrator exists yet. Owed: turn it on from the tenant console (MDIR-05), and see it in the app (M7).) |
| MDIR-02 | M7 | App first run with the built-in master (needs the M7 chooser; the M4 list API alone has no app screen) | Chooser shows; "Find my organisation" lists active, listed orgs |
| MDIR-03 | M4 | Tamper an entry (test proxy changes `rootFingerprint`) | The app drops it (`master.list.reject reason=signature`) |
| MDIR-04 | M4 | Search with `%`, `_` and accented names | Literal match; no SQL wildcard effect. Status: PARTIAL (2026-12-09: host-tested by `OrgListingTest` (escaping, 5 000 organisations); on `myserver` a `%` query answers 200 as a literal. Owed: accented names from the app, M7.) |
| MDIR-05 | M4 | Tenant console → Settings in a current browser, on a hub run by the master and on a standalone hub | Master mode: the "Organisation list" card shows the switch, the help line and the description with its counter; with the operator's switch off the switch is disabled and the card reads "Listing is turned off for <org> by the Flash operator."; turning it on and saving a description asks for a confirmation each, then `/api/v1/orgs/<slug>` shows the new line. Standalone: no card. Also: the Group policy card shows its "Allow personal/local groups" switch and saves (ERROR-1140). Status: TODO (code built 2026-12-09, M4-3; host-verified by `AdminApiTest` and `admin-ui-tests/listing.test.mjs`) |
| OJR-01 | M5 | Through the front door, an un-enrolled caller: `POST /o/<slug>/api/v1/org-join-requests`, then `GET` and `DELETE` its id with `X-Flash-Poll-Token` | `201` with `requestId`/`pollToken`; `GET` 200 `pending`; `DELETE` 204, a second `DELETE` 409. Status: PARTIAL (2026-12-09, `myserver`, build `ddfea65e`: `smoke.py` created a signed request on `beta-test` through the tunnel, polled it `pending`, withdrew it (204) and read it `cancelled`. The organisation's own switch was set in the database for that check (no tenant administrator yet, MTEN-06) and put back. Owed: the second `DELETE` 409 live, and the same from the app, M7.) |
| OJR-02 | M5 | Send a create whose note was changed after signing, one signed for another hub, one 6 minutes old, and the same body twice | Each `400 ERR_BAD_REQUEST` naming `proof` or `createdAtMs`; nothing stored. Status: PASS (2026-12-10, `myserver`, build `c645359f`, `tools/master-test-server/join_checks.py` on `beta-test`: a note changed after signing and a body signed for another hub each 400 naming `proof`, a body 6 minutes old 400 naming `createdAtMs`, the same body twice taken then 400; waiting went 0 -> 1, so only the good one was stored.) |
| OJR-03 | M5 | Ask twice from one device with the same key, then with another key; ask from an enrolled device | Same `requestId` with a new token (old token 404); `409 "A request from this device is already waiting."`; `409 "This device is already a member."`. Status: PARTIAL (2026-12-10, `myserver`, build `c645359f`, `tools/master-test-server/join_checks.py` on `beta-test`: the same key again kept the request id with a new token, the old token then 404 and the new one 200; another key for the same device 409 "A request from this device is already waiting.". Owed: "This device is already a member." from an enrolled device, in the device session.) |
| OJR-04 | M5 | Accept in the console into a department; poll; enrol with another key, then with the device's key | Poll shows `accepted` with `enrolToken`; other key `403 "This invite belongs to another device."` and the invite still unused; own key enrols into that department; the request reads `enrolled` with no token. Status: PARTIAL (2026-12-10, `myserver`, build `c645359f`, `tools/master-test-server/join_checks.py` on `beta-test`: the admin accepted (no department) and the poll showed `accepted` with an `enrolToken`. Owed: enrolment with another key (403) and with the device's own key, from the app, in the device session.) |
| OJR-05 | M5 | Reject with a reason (with a line break and surrounding spaces) | Poll shows `rejected` and the cleaned one-line reason; the device may ask again. Status: PASS (2026-12-10, `myserver`, build `c645359f`, `tools/master-test-server/join_checks.py` on `beta-test`: rejected with "  Not this week.
  Please ask again later.  "; the poll showed `rejected` with "Not this week. Please ask again later."; the same device then asked again and got a new request id.) |
| OJR-06 | M5 | A pending request past 14 days and an accepted one past 7 days (fake clock, or rows aged in a copy of the database) | Both read `expired` at once; the minute's sweep logs `orgjoin.sweep` and revokes the accepted one's invite; the token no longer enrols. Status: PASS (2026-12-10, `myserver`, on a copy: a waiting and an accepted request made on `beta-test`, backed up, restored with `restore-drill.sh --keep`, and only in the copy their `expires_at_ms` set to the past. Both polled `expired` at once; the minute's sweep wrote `system orgjoin.sweep pendingExpired=1 acceptedExpired=1 purged=0` to `admin_audit`, stored both as `expired`, dropped the accepted one's sealed token and revoked its invite in `hub_invites`, so the token cannot enrol. Copy removed; the live waiting request withdrawn.) |
| OJR-07 | M5 | Rate limits from one address: 6 creates, 4 creates from one device id, 121 polls of one request | 6th, 4th and 121st answer `429` with `Retry-After`; a full list of 500 waiting answers `429 "This organisation has too many waiting requests. Try again later."`. Status: PASS (2026-12-10, `myserver`, build `c645359f`, `tools/master-test-server/join_checks.py` on `beta-test`: from one address the 6th create 429 with `Retry-After`; from one device id the 4th 429 with `Retry-After`; one request polled 121 times, the 121st 429; filling the list to 500 waiting, the next create 429 "This organisation has too many waiting requests. Try again later."; all 500 withdrawn afterwards. Simulated addresses through the loopback front door, which trusts loopback.) |
| OJR-08 | M5 | Turn the organisation's listing off while a request waits; call with an `Authorization` header; open the console routes as a department head; call the routes on a standalone hub | `POST` 404, `GET`/`DELETE` still work; `400 "Join requests do not take an Authorization header."`; 403 for the head; standalone has no routes (401 without a bearer). Status: PARTIAL (2026-12-09 and 2026-12-10, `myserver`, build `c645359f`, `tools/master-test-server/join_checks.py` on `beta-test`: with the listing turned off a waiting request still polled `pending` and was withdrawn (204) while a new create answered 404; earlier, an `Authorization` header 400, an unknown id 404 and a deeper path 401 through the tunnel. Owed: the department head's 403 in a browser. Standalone: host-tested by `OrgJoinRoutesTest`.) |
| OJR-09 | M7 | Request from the app, admin accepts | Phone enrols by itself within 20 s in the foreground; "You're in {org}"; log shows `org.join step=created`, `step=poll status=accepted`, `step=enrolled` Status: PASS (2026-12-10, test master on `myserver`, debug build with the test master built in, org "Soko aerial": Infinix asked 09:38:43, accepted 09:39:03, enrolled 09:39:04; V760 asked 09:40:51, accepted 09:41:31, enrolled 09:41:32; both logs show `org.join step=created`, `step=poll status=accepted`, `step=enrolled`; owner saw both phones in the organisation) |
| OJR-10 | M7 | Admin accepts while the app is killed (Android) | Enrolled within 15 min via WorkManager (`org-join-poll`); the "Organisation" channel notification is shown Status: TODO (code built 2026-12-10, M7; host-tested by `OrgJoinFlowTest`, `MasterDirectoryClientTest`, `OrgJoinRequestClientTest` and `FlashOrgJoinMathTest`; needs a phone or desktop against the test master, M8) |
| OJR-11 | M7 | Admin rejects with a reason | The app shows the reason; a new request is possible Status: TODO (code built 2026-12-10, M7; host-tested by `OrgJoinFlowTest`, `MasterDirectoryClientTest`, `OrgJoinRequestClientTest` and `FlashOrgJoinMathTest`; needs a phone or desktop against the test master, M8) |
| OJR-12 | M7 | Request while already enrolled | Refused with "leave first" and a Leave button Status: TODO (code built 2026-12-10, M7; host-tested by `OrgJoinFlowTest`, `MasterDirectoryClientTest`, `OrgJoinRequestClientTest` and `FlashOrgJoinMathTest`; needs a phone or desktop against the test master, M8) |
| OJR-13 | M7 | Open an invite link while a request is pending | The app asks; "Use invite link" cancels the request Status: TODO (code built 2026-12-10, M7; host-tested by `OrgJoinFlowTest`, `MasterDirectoryClientTest`, `OrgJoinRequestClientTest` and `FlashOrgJoinMathTest`; needs a phone or desktop against the test master, M8) |
| OJR-14 | M7 | Request left for 14 days (fake clock on test server) | Expired; the app says so Status: TODO (code built 2026-12-10, M7; host-tested by `OrgJoinFlowTest`, `MasterDirectoryClientTest`, `OrgJoinRequestClientTest` and `FlashOrgJoinMathTest`; needs a phone or desktop against the test master, M8) |
| OJR-15 | M7 | Desktop request and accept | Same as OJR-09 on Windows Status: TODO (code built 2026-12-10, M7; host-tested by `OrgJoinFlowTest`, `MasterDirectoryClientTest`, `OrgJoinRequestClientTest` and `FlashOrgJoinMathTest`; needs a phone or desktop against the test master, M8) |
| OJR-16 | M7 | TalkBack over the chooser, list and sheet | Every control read correctly; 48 dp targets Status: TODO (code built 2026-12-10, M7; host-tested by `OrgJoinFlowTest`, `MasterDirectoryClientTest`, `OrgJoinRequestClientTest` and `FlashOrgJoinMathTest`; needs a phone or desktop against the test master, M8) |
| OJR-17 | M7 | Android debug build: Settings → Organisation list server → enter the test master's address and listing key, restart; then Reset | The list comes from the test master; an address that is not `https://` or a key that is not P-256 is refused with `settings_master_invalid`; Reset returns to the built-in server. The row is absent from a release build. Status: TODO (code built 2026-12-10, M7; host-tested by `OrgJoinFlowTest`, `MasterDirectoryClientTest`, `OrgJoinRequestClientTest` and `FlashOrgJoinMathTest`; needs a phone or desktop against the test master, M8) |
| OJR-18 | M7 | Build with only `-PflashMasterUrl` set, with `http://`, and with a listing key that is not P-256 | Each build fails naming the property; both empty builds without the list (every entry point hidden). Status: PARTIAL (2026-12-10, host, `:desktop:generateFlashMasterProperties`: only a URL, `http://`, a path and a non-EC key each failed naming the property; a valid pair and no values wrote the expected file. Owed: an Android build with no values showing no list entry point, on a device) |
| TENUX-01 | M8+ | Tenant console: accept a join request as **Department head** (pick a department, "Joins as: Department head") | The device enrols with role `dept_admin` in that department and shows as Head in the department panel; audit line `orgjoin.accept ... role=dept_admin`; accepting as head without a department is refused with "Choose a department for a department head." Status: TODO (built 2026-12-10, ADR-402; host-tested by `AdminApiTest.anAcceptedRequestCanEnrolAsTheHeadOfItsDepartmentButNeverAsAnAdministrator`, `OrgJoinRequestsTest.acceptingNeverMintsAnAdministratorAndAHeadNeedsADepartmentAndTheScope`, `simple.test.mjs`) |
| TENUX-02 | M8+ | Tenant console: open a department (tap its row), "Find someone to add" → pick a person; then "Make head", "Remove as head", "Remove" | Each change shows at once in the panel and in the department list (people count, "Head: …" line); the person's device sees its department change in the app Status: TODO (built 2026-12-10, ADR-402) |
| TENUX-03 | M8+ | Tenant console: "Invite to this department" from the panel, with "Joins as: Department head" | The invite form opens with the department filled in; the invite enrols the next device as head of it Status: TODO (built 2026-12-10, ADR-402) |
| TENUX-04 | M8+ | Tenant console on a phone (390 px): bottom bar, Home, People, Departments panel, accept dialog | Bottom bar reads Home, Requests, People, Departments, More; Home shows waiting/people/online/departments/invites and "Joined recently"; the department panel fills the screen; the accept dialog is a bottom sheet with full-width buttons; nothing scrolls sideways Status: TODO (built 2026-12-10; rendered headless at 390 px against a stub API with no horizontal overflow and no console errors) |
| MMON-01 | M8+ | Master console → Monitoring (phone and desktop) | Shows the master's uptime, memory, CPU, threads and disk; database connections and size; email counts; one card per organisation with devices of the limit, online now, waiting to join, open invites, departments, groups, queued messages, admins, answer time, delegation days left and database size; refreshes every 15 s Status: TODO (built 2026-12-10, ADR-402; host-tested by `MasterConsoleWebTest.monitoringNeedsASignedInOperatorAndShowsEachOrganisationsHealthAndCounts` and `master-ui-tests/model.test.mjs`) |
| MMON-02 | M8+ | Suspend one organisation, stop a hub (or break its database on a copy), fill an organisation near its device limit | "Needs attention" lists the stopped hub first (red), then the near-full organisation; a suspended organisation is not listed as an alarm Status: TODO (built 2026-12-10, ADR-402) |
| MMON-03 | M8+ | Monitoring with 50 organisations (the EXP-150 set) | The page answers within 5 s and the master's memory stays within its limit while it refreshes Status: TODO (measure) |
| CONS-01..07 | M6 | Simple console: setup link, optional TOTP, email login, `/console` entry, join requests, one-click invite, listing switch | Each page at 1440/768/390 px works; screenshots in `docs/testing/measurements/` Status: PARTIAL (2026-12-10, `myserver`, build `9bcd84dd` + ERROR-1142 fix: through the tunnel the master made `beta-test`'s first admin, its setup link set the password once, the admin signed in by email, `/o/beta-test/console/` served the SIMPLE page, and the sign-in, forgot and `/console` pages rendered in headless Chrome with no script error (`live-*` shots). Owed: a person in a browser over every page, signed in. Code built 2026-12-09, M6-1..M6-5; host-verified by `AdminApiTest`, `SimpleConsoleLinksTest`, `ConsoleEntryTest` and the admin UI Node tests; rendered against a stub API at all three widths, light and dark, in `docs/testing/measurements/2026-12-09-cons/` — a stub render, not this check) |
| CONS-08 | M6 | In a SIMPLE org: invite an admin, revoke a device, change a setting | No phone proof, approver or extra prompt is asked; each action is audited Status: TODO (code built 2026-12-09, M6-1/M6-5; host-verified by `AdminApiTest` and `admin-ui-tests/guarded.test.mjs`) |
| CONS-09 | M6 | The same actions on a self-hosted (FULL) hub | Phone proof is still demanded exactly as before (D-13 keeps FULL strict) Status: TODO (host-verified by `AdminApiTest` and `admin-ui-tests/guarded.test.mjs` FULL cases) |
| CONS-10 | M6 | Settings → Admins: add an admin, remove one, try to remove the last organisation admin | Invite email arrives; the removed admin is signed out; the last one is refused with `admins_last_owner` Status: TODO (code built 2026-12-09, M6-3a/M6-5; host-verified by `AdminApiTest`) |
| MAIL-01 | M6/M8 | Master console → Mail → Send test email | Arrives in the owner's inbox; `mail.send template=master_test status=sent` Status: TODO (code built 2026-12-09, M6-2..M6-5; host-verified by `MailOutboxTest`, `MailTemplatesTest`, `AngusMailTransportTest` against a local test SMTP server; a real mailbox is M8) |
| MAIL-02 | M6/M8 | Create an org with SMTP set | `admin_welcome` arrives; its link sets the password once; a second use shows `setup_link_used` Status: TODO (code built 2026-12-09, M6-2..M6-5; host-verified by `MailOutboxTest`, `MailTemplatesTest`, `AngusMailTransportTest` against a local test SMTP server; a real mailbox is M8) |
| MAIL-03 | M6/M8 | Tenant login → Forgot password? with a real address and with an unknown address | Same on-screen answer for both; only the real one gets `password_reset`; the link works for 60 min and once Status: TODO (code built 2026-12-09, M6-2..M6-5; host-verified by `MailOutboxTest`, `MailTemplatesTest`, `AngusMailTransportTest` against a local test SMTP server; a real mailbox is M8) |
| MAIL-04 | M6/M8 | Reset the password of an admin who has TOTP on | Password changes, TOTP is still asked at login; `password_changed` arrives Status: TODO (code built 2026-12-09, M6-2..M6-5; host-verified by `MailOutboxTest`, `MailTemplatesTest`, `AngusMailTransportTest` against a local test SMTP server; a real mailbox is M8) |
| MAIL-05 | M6/M8 | Master changes an admin's email | Old address gets `email_changed_old`, new gets `email_changed_new`; login works only with the new one; old sessions ended Status: TODO (code built 2026-12-09, M6-2..M6-5; host-verified by `MailOutboxTest`, `MailTemplatesTest`, `AngusMailTransportTest` against a local test SMTP server; a real mailbox is M8) |
| MAIL-06 | M6/M8 | Admin changes their own email in Settings | Confirmation link to the new address; until it is opened the old email still logs in Status: TODO (code built 2026-12-09, M6-2..M6-5; host-verified by `MailOutboxTest`, `MailTemplatesTest`, `AngusMailTransportTest` against a local test SMTP server; a real mailbox is M8) |
| MAIL-07 | M6/M8 | Stop SMTP (wrong password) and request a reset; fix it within 15 min | Row retries, then sends after the fix; no link in any log Status: TODO (code built 2026-12-09, M6-2..M6-5; host-verified by `MailOutboxTest`, `MailTemplatesTest`, `AngusMailTransportTest` against a local test SMTP server; a real mailbox is M8) |
| MAIL-08 | M6/M8 | Forgot password 4 times in an hour for one email | The 4th is not sent; the screen looks the same Status: TODO (code built 2026-12-09, M6-2..M6-5; host-verified by `MailOutboxTest`, `MailTemplatesTest`, `AngusMailTransportTest` against a local test SMTP server; a real mailbox is M8) |
| LOGO-01 | M6 | Upload a PNG logo during first setup | Shown in the console, the app's org list, the join sheet and the Hub card after joining Status: PARTIAL (2026-12-10, `myserver`: a PNG uploaded through the tunnel was stored as a 256 px PNG and removed again; not through the console page or the app yet. Code built 2026-12-09, M6-4/M6-5; console card host-verified by `admin-ui-tests/logo.test.mjs`; app side is M7) |
| LOGO-02 | M6 | Upload a phone JPEG photo with location data | Stored 256×256, no location metadata in the downloaded PNG Status: PASS (2026-12-10, `myserver`, build `c645359f`, `checks.py`: a 1200×900 JPEG with EXIF GPS (`fixtures/logo-with-gps.jpg`) through the tunnel was taken; the stored logo is a 256×256 PNG with only IHDR, IDAT and IEND and no `Exif` bytes. Host-verified by `LogoImageTest`. Photo from a real phone camera still welcome in the device session.) |
| LOGO-03 | M6 | Upload a GIF, a 2 MB image and an 8000 px image | Each refused with its own sentence Status: PASS (2026-12-10, `myserver`, build `c645359f`, `checks.py` through the tunnel: a GIF "Use a PNG or JPEG image.", a 1.4 MB PNG "This image is larger than 1 MB.", an 8000×8000 PNG "This image is larger than 4096 × 4096 pixels.") |
| LOGO-04 | M6 | Remove the logo | The app falls back to the coloured initial after the next list refresh Status: TODO (app side is M7) |
| CONS-11 | M6 | Master console → an organisation: Send password reset email, Change email (also to a taken and a malformed address), Remove authenticator, Unlock | The reset link is shown once and emailed; Change email refuses on the field with the plan's sentence; after each the table shows the hub's state; each is in the master audit. Status: TODO (code built 2026-12-09, M6-3b/M6-5; host-verified by `MasterConsoleWebTest` and `master-ui-tests/actions.test.mjs`) |
| CONS-12 | M6 | Master console → Mail with SMTP off, then on with one failing row | Off: "Email isn't set up. Links are shown here instead." and no test form; on: host and port, Retry now only on a row that will retry, and it sends within a minute. Status: TODO (code built 2026-12-09, M6-5; host-verified by `master-ui-tests/actions.test.mjs`) |
| CONS-13 | M6 | ERROR-1141 in a real browser: SIMPLE Settings with and without a logo, reload, then upload | No error either way; the stored logo is previewed after a reload and after an upload; People is in the sidebar and the phone menu; master tables keep their buttons inside the rows. Status: TODO (fixed 2026-12-09; stub render only) |
| CONS-14 | M6 | ERROR-1142 with a browser: open `https://<master>/o/<slug>/console/` and upload a logo of about 500 KB from Settings | The page opens (no redirect loop); the upload is taken and previewed. Status: PARTIAL (2026-12-10, `myserver`: the page answers 200 and `smoke.py`'s upload passed through the tunnel; a person's browser upload is owed) |

### Stream C — Cloudflare ([INTERNET-CALLS-CLOUDFLARE-PLAN](../plans/INTERNET-CALLS-CLOUDFLARE-PLAN.md))

| ID | Phase | Check | Pass |
|---|---|---|---|
| CFTURN-01 | C1 | Standalone test hub with `FLASH_TURN_PROVIDER=cloudflare`: 1:1 voice call, a phone on mobile data and the desktop on home Wi-Fi | Audio both ways for 5 min; call stats show the selected pair; hub log `cf.api op=turn status=201`. Status: TODO (code written 2026-12-11 on `feature/internet-calls` without a build: not compiled, not run; host tests written, not run) |
| CFTURN-02 | C1 | The same with the relay-only privacy switch on (ADR-373) | Candidate type `relay` on both sides; the call works. Status: TODO (code written 2026-12-11 on `feature/internet-calls` without a build: not compiled, not run; host tests written, not run) |
| CFTURN-03 | C1 | A 1:1 video call longer than the TTL (`FLASH_CALL_ICE_TTL_SECONDS=600`) | No drop across the 450 s renewal; a second `cf.api op=turn` appears. Status: TODO (code written 2026-12-11 on `feature/internet-calls` without a build: not compiled, not run; host tests written, not run) |
| CFTURN-04 | C1 | A group video call, 3 members on 3 networks | All tiles live; `call.sharedenc` shows one encode on the Android sender. Status: TODO (code written 2026-12-11 on `feature/internet-calls` without a build: not compiled, not run; host tests written, not run) |
| CFTURN-05 | C1 | A LAN call between two devices on one Wi-Fi with the hub reachable | **No** `cf.api` line during the call; candidate type `host`. Host halves: `LanCallNeverTouchesTurnTest` (`:core:calling`) and `CloudflareIsolationTest` (`:server:calls`). Status: TODO (code written 2026-12-11 on `feature/internet-calls` without a build: not compiled, not run; host tests written, not run) |
| CFTURN-06 | C1 | Hub with a wrong token file | Internet calls show unavailable or STUN only; no crash; the log has the status only. Status: TODO (code written 2026-12-11 on `feature/internet-calls` without a build: not compiled, not run; host tests written, not run) |
| CFTURN-07 | C2 | Master test server: a 10-min relay call in an org, then wait 2 h and open the master Cloudflare page | The org's and the account's usage grow by about what the call stats show (sampled); "Checked" updates. Status: TODO (code written 2026-12-11 on `feature/internet-calls` without a build: not compiled, not run; host tests written, not run) |
| CFTURN-08 | C2 | A LAN call | Usage unchanged. Status: TODO (code written 2026-12-11 on `feature/internet-calls` without a build: not compiled, not run; host tests written, not run) |
| CFACC-01 | C1 (master) | Add an account with a valid token | Saved; the `flash-verify-…` key is gone again in the Cloudflare dashboard; the console never shows the token. Status: TODO (code written 2026-12-11 on `feature/internet-calls` without a build: not compiled, not run; host tests written, not run) |
| CFACC-02 | C1 (master) | Add an account with a token without Account Analytics | Refused with "This token can't read analytics (Cloudflare answered …)."; nothing saved. Status: TODO (code written 2026-12-11 on `feature/internet-calls` without a build: not compiled, not run; host tests written, not run) |
| CFACC-03 | C1 (master) | Org A on account 1, org B on account 2; a call in each | Each org's calls use its own `flash-org-<slug>` key (dashboard). Status: TODO (code written 2026-12-11 on `feature/internet-calls` without a build: not compiled, not run; host tests written, not run) |
| CFACC-04 | C1 (master) | Two orgs on one account | Two keys in that account, one per org. Status: TODO (code written 2026-12-11 on `feature/internet-calls` without a build: not compiled, not run; host tests written, not run) |
| CFACC-05 | C1 (master) | Move an org to another account | A new key is created before the old one is deleted; calls keep working. Status: TODO (code written 2026-12-11 on `feature/internet-calls` without a build: not compiled, not run; host tests written, not run) |
| CFACC-06 | C1 (master) | Break the primary key (delete it in the dashboard) while a backup is set | Calls still connect; `failover=backup org=<slug>` in the log. The console does **not** show this failure (ADR-398 deviation). Status: TODO (code written 2026-12-11 on `feature/internet-calls` without a build: not compiled, not run; host tests written, not run) |
| CFACC-07 | C2 | Set "Warn at" to 1 % on a test account and make a call; set `FLASH_MASTER_ALERT_EMAILS` | One banner on Organisations, one `cf.usage.warn` audit entry and one email that month. Status: TODO (code written 2026-12-11 on `feature/internet-calls` without a build: not compiled, not run; host tests written, not run) |
| CFACC-08 | C2 | Restart the master | Accounts, assignments and usage history are intact; tokens still work. Status: TODO (code written 2026-12-11 on `feature/internet-calls` without a build: not compiled, not run; host tests written, not run) |
| CFTURN-09 | C4 | — | OBSOLETE before written: push is on hold (D-15) |
| CFSFU-01 | C3 | 4-device internet video group call (LTE + Wi-Fi, all `sfu1`, hub with Cloudflare SFU app secrets) | All 4 publish once over one SFU `PeerConnection` (`cf.sfu op=gen_ready gen=1`); smooth two-way audio + video; hub sees only `cf.sfu` control-plane calls, zero media bytes. Status: TODO (C3 host-verified 2026-12-13; device + test-server run owed) |
| CFSFU-02 | C3 | 8-person online SFU video call (`FlashGroupCallLimits.MAX_VIDEO_PARTICIPANTS = 8`) + tile scroll/pin | 9th joiner receives `gfull` / server `409`; each receiver holds all 7 remote audio tracks and at most 4 remote video tracks; pinning/scrolling swaps visible video MIDs (`unsubscribe` + `subscribe`) without interrupting audio. Status: TODO (host-verified by `SfuSubscriptionPlannerTest` & `CallSfuServiceTest`; live 8-device run owed) |
| CFSFU-03 | C3-E2EE | Mandatory E2EE media verification on SFU (Android + Desktop) | Every sender/receiver attaches `PlatformFrameCryptorSession` (`call.e2ee op=key_installed`); decryptor without group epoch key drops frames (fail-closed, zero cleartext media); missing `GROUP_SEALED_V1` key refuses SFU. Status: TODO (host-verified by `FrameCryptorWireCodecTest` & `SfuGroupMediaTransportTest`; packet/media inspection on test SFU owed) |
| CFSFU-04 | C3-E2EE | Cross-platform Android ↔ Desktop E2EE SFU call (VP8, H.264, Opus) | Android `org.webrtc.FrameCryptor` and Desktop `RTCEncodedFrameTransformer` decrypt each other's audio and video frames cleanly with no green/corrupt frames or H.264 RBSP artifacts. Status: TODO (wire format golden-vector verified by `FrameCryptorWireCodecTest`; live Android↔Desktop SFU run owed) |
| CFSFU-05 | C3-E2EE | Mid-call `GROUP_SEALED_V1` epoch key rotation (member join/leave during active SFU call) | New epoch key installs into slot `floorMod(epoch, 16)` without dropping the call; remaining members recover cleanly within one keyframe; removed member cannot decrypt post-rotation frames. Status: TODO (host-verified by `FrameCryptorWireCodecTest` & `SfuGroupMediaTransportTest`; live run owed) |
| CFSFU-06 | C3 | Mixed old/new group call (one member build lacks `sfu1`) | Initiator selects `TURN_MESH` (never splits); all members join the same mesh call and hear/see each other. Status: TODO (host-verified by `GroupCallRouteSelectorTest`; live mixed-build run owed) |
| CFSFU-07 | C3 | LAN-only group call with SFU-enabled hub reachable | Initiator selects `LAN_MESH`; zero `/api/v1/calls/{callId}/sfu/*` and zero `cf.api op=sfu.*` calls occur. Status: TODO (host-verified by `GroupCallRouteSelectorTest` & `LanCallNeverTouchesTurnTest`; live LAN run owed) |
| CFSFU-08 | C3 | Brief network hiccup (`IceConnectionState.Disconnected` >= 5 s) on one SFU participant | Client runs ICE restart (`cf.sfu op=ice_restart`) on same generation and media resumes without recreating the session; transient < 5 s drop does not trigger restart. Status: TODO (host-verified by `SfuGroupMediaTransportTest`; live LTE toggle owed) |
| CFSFU-09 | C3 | Hard transport loss (`PeerConnectionState.Failed`) and repeated failure cap (3 failures in 60 s) | First failure closes old PC, creates `generation + 1` SFU session, re-publishes/re-subscribes, announces `sg=2`, and ignores stale gen-1 events; 3 failures inside 60 s end the call cleanly with `"Internet call lost"`. Status: TODO (host-verified by `SfuGroupMediaTransportTest` & `FlashCallMediaTextTest`; live run owed) |
| CFSFU-10 | C3 | Security abuse checks against live hub SFU routes | Non-member gets `403`; subscribing to a forged/non-member `publisherDeviceId` gets `403` (`cf.sfu ... reason=forged_or_non_member`); SDP > 64 KiB and > 4 published tracks are rejected (`400`/`413`); secrets never appear in logs. Status: TODO (host-verified by `CallSfuServiceTest` & `CallSfuRoutesTest`; live test-server smoke owed) |

### CUST-03 — Enter key (CHAT-CUSTOMIZATION-PORT §4 C3, §10)

- Setup: Android with hardware and soft keyboards (CJK and predictive IMEs), desktop. Include RTL, dark theme, keyboard-only and TalkBack, 320 dp, 200% text and LOW/ULTRA_LOW.
- Steps: search Chats for Enter key. Select each mode and relaunch after a process kill. Try Enter and numpad Enter with Shift and Ctrl, hold while composing, quickly type then delete, paste multiline text, open emoji picker and press Enter. Try spaces, one staged file without text and an already sending file. Reset.
- Pass: shortcuts match chosen mode and reset to platform. Shift adds a line. A composition commits once without sending. Rapid edits persist. Paste and picker selection never submit. Blank text sends only a ready file, once. Android requests Send only for Enter sends. Record actual key displayed by each multiline IME. Labels and selected state remain readable and announced.
- Status: TODO

### CUST-04 — Quick reactions (CHAT-CUSTOMIZATION-PORT §4 C4, §10)

- Setup: desktop and Android, active chat and Settings. Include 320 dp, RTL, 200% font, keyboard-only, TalkBack, dark mode, LOW and ULTRA_LOW.
- Steps: choose six emoji including a duplicate, reorder by long-press drag and arrows, cancel a drag, kill and relaunch. Check an unsupported glyph. In landscape with a long outgoing message, Close must stay clear of every action. Open a chat, change the double-tap switch both ways and reopen the context menu. Try single tap, double tap and manual reactions, then Reset.
- Pass: all six choices remain reachable and ordered, duplicates swap, cancelled drags discard, unsupported glyph stays stored. Off removes single-tap delay and quick action. On toggles 👍 once. Manual reactions always work where permitted. Reset restores the original six and page reset enables double-tap.
- Status: TODO

### CUST-06 — Choose a wallpaper for one chat or all chats (CHAT-CUSTOMIZATION-PORT §4 C6)

- Setup — Android and desktop, including LOW and ULTRA_LOW. Repeat after a cold restart and with RTL, 320 dp, 200% text, keyboard and TalkBack.
- Steps and pass criteria — Set separate group and direct overrides, change All chats, undo both, reset inheritance, delete individually and in bulk, switch rapidly and reopen. Verify no wrong ground, archived overrides survive and ULTRA_LOW uses a flat ground. Confirm the oldest of 201 is evicted. Missing photos fall through under C9. Controls remain reachable and the choice survives restart without clipping.
- Status: TODO

### CUST-06-SIGNOFF — Choose a wallpaper for one chat or all chats (CHAT-CUSTOMIZATION-PORT §5.5)

- Setup — owner, both hosts and research references from the design.
- Compare light and dark captures from CUST-06 against the reference. Pass only with the owner's explicit visual acceptance.
- Status: TODO

### CUST-07 — Choose Compact or Comfortable previews in Settings → Chats (CHAT-CUSTOMIZATION-PORT §4 C7)

- Setup — Android and desktop, including LOW and ULTRA_LOW. Repeat after a cold restart and with RTL, 320 dp, 200% text, keyboard and TalkBack.
- Steps and pass criteria — Switch between Compact and Comfortable on phones, tablets and desktop with drafts, typing, group senders, voice notes, attachments and active catch-up. Check ellipsis on the first or second line respectively, folder filters, archive, search, resize across 600 dp, swipe and right click. Verify smooth scrolling under CUST-PERF-01. Controls remain reachable and the choice survives restart without clipping.
- Status: TODO

### CUST-08 — Create a theme from a colour and preview light and dark modes (CHAT-CUSTOMIZATION-PORT §4 C8)

- Setup — Android and desktop, including LOW and ULTRA_LOW. Repeat after a cold restart and with RTL, 320 dp, 200% text, keyboard and TalkBack.
- Steps and pass criteria — Create a very light and very dark theme with slider, swatches and hex. Check live previews, adjustment notice, invalid hex, empty and duplicate name, full library, cancellation, deleting selected and non-selected themes, upgrade from a single import and export/re-import. Selection and previews must agree. Controls remain reachable and the choice survives restart without clipping.
- Status: TODO

### CUST-08-SIGNOFF — Create a theme from a colour and preview light and dark modes (CHAT-CUSTOMIZATION-PORT §5.5)

- Setup — owner, both hosts and research references from the design.
- Compare light and dark captures from CUST-08 against the reference. Pass only with the owner's explicit visual acceptance.
- Status: TODO

### CUST-09 — Use a private photo as the wallpaper for one chat or all chats (CHAT-CUSTOMIZATION-PORT §4 C9)

- Setup — Android and desktop, including LOW and ULTRA_LOW. Repeat after a cold restart and with RTL, 320 dp, 200% text, keyboard and TalkBack.
- Steps and pass criteria — On both hosts select local and global photos. Drag, adjust dim 0/30/60%, toggle blur, change mode, undo, restart and test missing-file inheritance. Test cancellation, storage full, garbage, HEIC, WebP, first GIF frame, all orientations and duplicates. Unsupported formats must give a sentence. Check fallback, backup exclusion, cleanup, contrast, 1280 px LOW and average-only ULTRA_LOW. Measure 12 and 50 MP import time and peak memory on the slowest phone and verify idle capture remains zero. Controls remain reachable and the choice survives restart without clipping.
- Status: TODO

### CUST-09-SIGNOFF — Use a private photo as the wallpaper for one chat or all chats (CHAT-CUSTOMIZATION-PORT §5.5)

- Setup — owner, both hosts and research references from the design.
- Compare light and dark captures from CUST-09 against the reference. Pass only with the owner's explicit visual acceptance.
- Status: TODO

### CUST-10 — Choose folder icons on both hosts and a desktop side rail (CHAT-CUSTOMIZATION-PORT §4 C10)

- Setup — Android and desktop, including LOW and ULTRA_LOW. Repeat after a cold restart and with RTL, 320 dp, 200% text, keyboard and TalkBack.
- Steps and pass criteria — Create 20 folders with icons and unread counts. Rename the last to the longest allowed name. Select it by arrow keys and Enter. Resize below and above 840 dp, checking scroll, focus, visible count, label ellipsis, same selection and Edit. Search, multi-select and archive hide both variants. Switch back to top bar. Check icons, removal, large text and spoken labels on Android as well. Controls remain reachable and the choice survives restart without clipping.
- Status: TODO

### CUST-10-SIGNOFF — Choose folder icons on both hosts and a desktop side rail (CHAT-CUSTOMIZATION-PORT §5.5)

- Setup — owner, both hosts and research references from the design.
- Compare light and dark captures from CUST-10 against the reference. Pass only with the owner's explicit visual acceptance.
- Status: TODO

### CUST-11 — Suggest a chat look to a trusted direct peer and choose whether to apply it (CHAT-CUSTOMIZATION-PORT §4 C11)

- Setup — Android and desktop, including LOW and ULTRA_LOW. Repeat after a cold restart and with RTL, 320 dp, 200% text, keyboard and TalkBack.
- Steps and pass criteria — Pair Android and desktop, also test permitted ORG colleagues and strangers. Verify the button is absent for groups, no lk1, revoked trust and photos. Inspect the direct envelope. Queue offline after HELLO, restart, reconnect with and without lk1, delete before delivery, revoke before send and before Apply. Flood offers, tap stale actions, send unknown keys and extreme custom colours. Check Keep mine, one-shot Apply, no changes to another chat or global settings even at capacity, typing and scroll anchoring. Controls remain reachable and the choice survives restart without clipping.
- Status: TODO

### CUST-12 — Reduce visual effects with the system battery saver or below 15% (CHAT-CUSTOMIZATION-PORT §4 C12)

- Setup — Android and desktop, including LOW and ULTRA_LOW. Repeat after a cold restart and with RTL, 320 dp, 200% text, keyboard and TalkBack.
- Steps and pass criteria — Enable each mode on Android and desktop, check launch, both desktop windows, OS changes and charging through 14, 15, 17, 20 and 21%. Rotate at 17% after reaching 14%. Test no battery, missing power service, Windows saver on mains, Linux and Mac. Toggle during a call and a transfer. Confirm only motion, wash, glass, blur, palette and launch change. Check unchanged tiers, codecs, transfer rates and restoration of original UI choices. Controls remain reachable and the choice survives restart without clipping.
- Status: TODO

### CUST-05 — Message text size (CHAT-CUSTOMIZATION-PORT §4 C5, Q3)

- Setup: Android and desktop. Use 320 dp, both directions, light/dark, LOW/ULTRA_LOW, keyboard and TalkBack. Prepare mixed Arabic and English text with punctuation, a long highlighted link, reply, captioned album, emoji-only message and a grouped outgoing sequence with wash.
- Steps: compare all five choices at OS font 100% and 200%. Check the preview against a conversation, search, long-press focus, page back, add a reaction, switch chats and relaunch after a process kill. Reset.
- Pass: only message content and quoted replies change size. Inline time wraps cleanly. No clipped glyphs or overlap, broken grouped corners or lost wash. Search, link hit boxes, paging and DT-05 anchors work. Settings labels remain readable, size and selection announced. At OS 200%, 130% and 150% reach the same ceiling. Reset returns to 100%.
- Status: TODO

### CUST-05-SIGNOFF — Owner look review (CHAT-CUSTOMIZATION-PORT §5.5, §10)

- Setup: owner, Telegram references T14/T15, CUST-05 on both hosts and desktop/build/reports/chat-text-size/preview-{100,200}.png from DesktopChatTextScaleTest.
- Steps: compare readability, reflow, size control and preview with the references, allowing the deviations in message-bubble.md.
- Pass: owner explicitly accepts the C5 appearance on both hosts. Record date, build and devices before continuing to C6.
- Status: TODO

### CUST-PERF-01 — Seeded conversation scroll (CHAT-CUSTOMIZATION-PORT §5.4)

- Setup: slowest Android phone, benchmark seeded conversation journey, baseline and C5 at 150%. Repeat after C6/C9 photo wallpaper and C7 Comfortable become available.
- Steps: run identical scrolling journeys at each setting and capture frame timings and allocations.
- Pass: meets CHAT-BUBBLES-TELEGRAM-UPGRADE §5.4 scroll budget, with no new per-frame allocations. Log measurements in logs/experiments.md.
- Status: TODO

### CUST-05-TIME — Compact message timestamps (C5 review, ERROR-1146)

- Setup: Android and desktop, narrow and wide chats. Include LTR and RTL interfaces, mixed paragraphs, 85–150% message size and 100–200% system size.
- Steps: compare "ok" and "See you at noon." in outgoing bubbles. Reply to "Meet me by the library?" and check both times. Test a trailing newline, a long last line, a group count, reactions, an invite, a caption and ULTRA_LOW. Tap time and delivery ticks separately, long-press, right-click and try TalkBack.
- Pass: at default size no extra time row on the sample reply. Body text keeps its size, the clock and ticks never overlap the text, and a crowded line or explicit break can still use a footer. In standard text bubbles and captions, time opens Message options and the badge opens Message Info when offered. Invites retain the menu button. ULTRA_LOW keeps its plain clock. Verify long press and secondary click. Resize the desktop pane through 700–745 dp and check for abrupt changes in line length.
- Status: TODO

## 2026-12-13 — Chrome backdrop blur (ADR-403, `docs/plans/CHROME-BACKDROP-BLUR.md`)

Implemented Phases 0–4 and 6 on `feature/chrome-backdrop-blur` (host-verified only; no Android phone touched; Phase 5 vibrancy skipped pending `BLUR-SIGNOFF`). Unblocks `P1W2-GLASS-02`.

### BLUR-01 — Live frosted blur on Android 31+ HIGH tier
- **Setup:** Android 31+ phone, HIGH performance tier, "Translucent chat bars" on.
- **Steps:** Scroll a chat containing photos, text, and high-contrast messages under the header and composer in both light and dark modes.
- **Pass:** Frosted blur is visible behind both bars and follows the scroll without frame lag; header/composer text and icons stay readable.
- **Source:** `docs/plans/CHROME-BACKDROP-BLUR.md` §10, ADR-403.
- **Status:** TODO.

### BLUR-02 — Performance budget on slowest owned phone
- **Setup:** Slowest owned Android phone, seeded conversation (`flash.benchmark.conversationTitle`), release/benchmark build.
- **Steps:** Run `dumpsys gfxinfo` and Macrobenchmark `StartupBenchmark#conversationBackdropBlurScroll20s` with Blur on vs Tint baseline.
- **Pass:** P90 frame time and janky-frame % are within Tint baseline + 10 %, and Macrobenchmark P90 `frameOverrunMs <= 0` (section 5.4); otherwise keep that tier on Tint and record in ADR-403.
- **Source:** `docs/plans/CHROME-BACKDROP-BLUR.md` §5.4, §10, ADR-403.
- **Status:** TODO.

### BLUR-03 — Zero idle capture and blur cost
- **Setup:** Android 31+ HIGH-tier phone (and GPU Desktop), open chat settled idle for 20 s with a blinking composer cursor and typing indicator / presence pulse.
- **Steps:** Run `StartupBenchmark#conversationBackdropBlurIdle20s` or profile GPU / read `FlashBackdrop.recordCount` and `blurPassCount` after settling.
- **Pass:** Zero source records and zero blur passes after the list settles.
- **Source:** `docs/plans/CHROME-BACKDROP-BLUR.md` §5.4, §10, ADR-403.
- **Status:** TODO.

### BLUR-04 — Android API < 31 graceful fallback to Tint
- **Setup:** Android 29 or 30 phone (plus emulator policy check if needed).
- **Steps:** Open Settings → Appearance and open a conversation with "Translucent chat bars" on.
- **Pass:** Crisp Tint renders with no blur and no crash; the Settings subtitle says `"Tinted on this device"`.
- **Source:** `docs/plans/CHROME-BACKDROP-BLUR.md` §10, ADR-403.
- **Status:** TODO.

### BLUR-05 — Inline media and voice messages under the header
- **Setup:** Android 31+ phone and GPU Desktop, chat containing video thumbnails, voice messages playing, and high-contrast photos scrolling under the header.
- **Steps:** Scroll video cards and active voice waveforms beneath the header and composer; open full-screen media viewer and return.
- **Pass:** No black hole or stale capture; if any future non-capturable surface intersects the sampling margin, the chrome switches cleanly to Tint (D8).
- **Source:** `docs/plans/CHROME-BACKDROP-BLUR.md` §3 D8, §10, ADR-403.
- **Status:** TODO.

### BLUR-06 — Desktop GPU resize, minimize/restore, and DPI scaling
- **Setup:** Desktop with a GPU Skiko renderer (`OPENGL`/`DIRECT3D`/`VULKAN`/`METAL`), 100 % and 150 % OS display scale.
- **Steps:** Resize the window smoothly (including odd non-multiple-of-4 pixel widths/heights), minimize and restore, and scroll a conversation.
- **Pass:** Blur follows the scroll with no stale frame, no dark right/bottom edge fringe, and no stutter on resize.
- **Source:** `docs/plans/CHROME-BACKDROP-BLUR.md` §10, ADR-403.
- **Status:** TODO.

### BLUR-07 — Desktop software renderer and Windows "Transparency effects" off
- **Setup:** Desktop launched with `SKIKO_RENDER_API=SOFTWARE_FAST`, and Windows desktop with Settings → Personalization → Colors → "Transparency effects" toggled off.
- **Steps:** Inspect Settings → Appearance subtitle and open a conversation in each mode.
- **Pass:** Software renderer uses Tint with subtitle `"Tinted on this device"`. Windows "Transparency effects" off makes bars solid (`None`, Q5) with subtitle `"Solid while Windows transparency effects are off"`.
- **Source:** `docs/plans/CHROME-BACKDROP-BLUR.md` §10, Q5, ADR-403.
- **Status:** TODO.

### BLUR-08 — Security, password, and enrolment sheets never blur or leak into capture
- **Setup:** Android 31+ phone and GPU Desktop, open conversation with Blur active.
- **Steps:** Open Encryption info sheet, Hub key verification sheet, Enrolment dialog, context menu, and overflow menu over the conversation.
- **Pass:** Every sheet/menu is opaque and nothing inside it is blurred or captured into the header/composer backdrop.
- **Source:** `docs/plans/CHROME-BACKDROP-BLUR.md` §3 D7, §10, ADR-403.
- **Status:** TODO.

### BLUR-09 — Live preference toggle, reduced motion, and performance tiers
- **Setup:** Android 31+ phone and GPU Desktop with an open conversation.
- **Steps:** Toggle "Translucent chat bars" off/on while the chat is open; enable reduced motion; switch to MEDIUM / LOW / ULTRA_LOW performance tier.
- **Pass:** Chrome immediately switches between `None`, `Tint`, and `Blur` per policy (`FlashChromeGlassPolicy`) without restarting the conversation.
- **Source:** `docs/plans/CHROME-BACKDROP-BLUR.md` §10, Q1, ADR-403.
- **Status:** TODO.

### BLUR-10 — Wallpaper presets and custom colours in light and dark
- **Setup:** Android 31+ phone and GPU Desktop, light and dark themes.
- **Steps:** Test Aurora, Ember, Signal, Blueprint, Draft, Pulse, Graphite, and Custom colour wallpapers while scrolling messages under the header and composer.
- **Pass:** Text (`>= 4.5:1`) and icons (`>= 3:1`) remain readable; no distracting banding at `16 dp` / `1/4` downsample.
- **Source:** `docs/plans/CHROME-BACKDROP-BLUR.md` §10, D6, ADR-403.
- **Status:** TODO.

### BLUR-SIGNOFF — Owner visual sign-off vs Telegram reference
- **Setup:** Owner compares side-by-side Telegram and Flash stills plus a short scroll capture over matching high-contrast chat content.
- **Steps:** Review frost softness, legibility, edge behavior, and scroll smoothness. Decide whether Phase 5 vibrancy pass (AGSL/SkSL saturation+noise) is needed (Q4).
- **Pass:** Owner explicitly marks PASS (and confirms Phase 5 is skipped or approved).
- **Source:** `docs/plans/CHROME-BACKDROP-BLUR.md` §4 Phase 4/5, §10, Q4, ADR-403.
- **Status:** TODO.
