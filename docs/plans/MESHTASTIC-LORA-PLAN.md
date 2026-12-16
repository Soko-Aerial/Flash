# Plan L: Meshtastic LoRa mesh radios in `:core:radio`

**Date:** 2026-12-11
**Status:** PROPOSED. Docs only; nothing has been built. The owner's PC is down to 4 GB RAM, so no Gradle runs until a bigger machine is available.
**Decision records:**
- ADR-401 in `docs/decisions.md` (this plan).
- ADR-173 amendment of 2026-12-11: short recorded voice messages are allowed for LoRa mesh radios only.

**First host app:** SigTrack FieldCom, for use at sea by fishermen, relay masts, shore stations, and navy and land monitors. SigTrack's side is planned in `sigtrack-android/docs/plans/2026-12-11-meshtastic-lora-plan.md` (ADR-074 there).

**Builds on:**
- [Plan R](RADIO-GATEWAY-PLAN.md) (ADR-173, as amended).
- [Radio modes](RADIO-MODES-IMPLEMENTATION.md), Mode 4 Tactical Radar and Mode 2 Base Station Relay.
- ADR-201 / ADR-213 (outbox port) and ADR-227 (the radio is a per-chat fallback, not a transport).

## 0. Owner direction (2026-12-11, SigTrack session)

- "I got some Meshtastic radios to incorporate into SigTrack mobile so it can be used at sea." The device is the Seeed Studio SenseCAP MeshTracker X1.
- "There will be relays, and it's not confirmed whether every fisherman will carry one."
- "The PTT should be built into SigTrack, since SigTrack will connect through Bluetooth."
- "Every device should broadcast its position to SigTrack or a station so the navy or land monitors can see it, and we should be able to send SOS between them."
- "Can SigTrack connected to the X1 configure it, rather than us doing it manually?"
- "I think this should be in Flash." Then: "create the plans and the ADR change."

## 1. Summary and rules

Flash becomes a Meshtastic client. A phone talks to the radio over Bluetooth LE, and a PC over USB serial. The radio keeps its stock Meshtastic firmware, and Flash never ships custom firmware. The radio is a second radio kind in `:core:radio`, next to the KISS handheld.

1. **Optional, off by default.** This is Plan R rule 1. With it off, nothing touches Bluetooth and no permission is asked.
2. **Stock firmware, documented client API only.** Flash uses the ToRadio/FromRadio protobuf stream and Meshtastic's admin messages. No fork.
3. **Reuse what `:core:radio` has.** That covers find, pair and connect (Plan R §6), remembered radios, the authorisation gate, service policy, the outbox port, and Mode 4's position state. Only the link, the codec and the mesh engine are new.
4. **Speak native Meshtastic where others must understand.** Radio-only units (fishermen without phones), relays, shore stations and the Meshtastic app all need positions, text and SOS alerts in Meshtastic's own formats. Flash-only data (SOS acknowledgements, voice messages) goes on a private port.
5. **Airtime is the scarce resource.** Every radio shares one slow channel, so the order is fixed: SOS, then acknowledgements, then positions, then text, then voice. Voice is refused when the channel is busy (§9).
6. **No claim without hardware.** Every number below that is not marked *measured* is an estimate or a vendor figure. Phase L0 measures them.

## 2. Hardware: SenseCAP MeshTracker X1 (vendor facts, checked 2026-12-11)

| Fact | Value | Design consequence |
|---|---|---|
| MCU / link to phone | Nordic nRF52840, Bluetooth LE | BLE GATT on Android; no Bluetooth Classic SPP like the VR-N76 |
| Radio | Semtech LR2021, 863–928 MHz | Region setting must match the country of use (OD-L4) |
| GNSS | Dual band L1 + L5 | The radio has its own position, even with the phone off |
| Other | IP66; 1100 mAh, "up to 5 days"; buzzer and vibration; no screen, Wi-Fi or audio | Alerts buzz on the radio; no audio on the radio itself; no Wi-Fi, so a station needs another radio type or a USB host (§11) |
| Range claim | About 8 km "in ideal conditions" (Seeed) | At sea, the horizon limits range more than power does (§10) |
| Firmware | Needs a Meshtastic build newer than 2.7.26 (Seeed wiki) | Pin a minimum firmware version and refuse older ones with a clear message |
| Button | Power on/off documented. No SOS function documented for Meshtastic | Radio-only SOS is unknown: bench test MESH-B03 (OD-L5) |
| Node list | nRF52 builds keep the 80 most recently heard nodes (firmware 2.5.13) | A memory limit per radio, not a mesh size limit. Flash keeps its own list |

## 3. How this differs from the KISS radio

| | KISS handheld (Plan R) | Meshtastic LoRa |
|---|---|---|
| Network | One frequency; everyone hears everyone; no forwarding | Managed-flood mesh. Packets hop up to 3 times by default (7 at most), through any radio with the same LoRa settings, even one that cannot decrypt them |
| Encryption | Flash AEAD (Profile M) per pairing | The firmware encrypts with a per-channel key (AES). Up to 8 channels (index 0 to 7), all sharing the primary channel's modem settings and frequency slot |
| Addressing | Flash device id / callsign | 32-bit node number; the node's long and short name |
| Payload | About 192-byte protected body | `Data.payload` up to about 233 bytes (verify at L1) |
| Position | Flash `BEACON` (proposed) | Native `POSITION_APP`, sent by the radio from its own GNSS |
| Config | Not over the link | Full config through `ADMIN_APP` over the local link |
| Peers without Flash | None | Expected: radio-only units, relays, stations, the Meshtastic app |

## 4. Link layer

- **Android: BLE GATT.**
  - ToRadio characteristic: `f75c76d2-129e-4dad-a1dd-7866124401e7`.
  - FromRadio characteristic: `8ba2bcc2-ee02-4a55-a531-c525c5e454d5`.
  - A FromNum characteristic notifies when FromRadio has data.
  - The service UUID and the FromNum UUID must be taken from the current client API docs at L2; they are not recorded here.
  - Each write is one ToRadio message, and each read returns one FromRadio message, until a read comes back empty.
- **Desktop and USB: serial stream.** Each message is framed as `0x94 0xC3` + a 16-bit big-endian length + the protobuf (verify at L2). This fits the existing serial catalogue and `ByteLink`.
- **New `PacketLink`.** BLE is message-based, not a byte stream, so a small `PacketLink` (`send(bytes)`, `incoming: Flow<ByteArray>`, `close()`) sits beside `ByteLink`. A serial adapter turns a `ByteLink` into a `PacketLink` using the framing above.
- **Handshake.**
  - The host sends `want_config_id`.
  - The radio replies with `my_info`, the node list, config, module config, channels, and `config_complete_id` with the same id.
  - Live packets follow.
  - A reconnect repeats the handshake, and Flash's node list is rebuilt from it.
- **Pairing.**
  - Meshtastic BLE uses a PIN. Screenless devices such as the X1 use a fixed PIN (default and behaviour to be verified on the X1, MESH-B06).
  - Provisioning (§6) sets a per-radio PIN so strangers cannot connect and reconfigure it.
  - As in Plan R §6, OS pairing is not Flash trust.

## 5. Protocol codec and the licence question (OD-L1, decide before L1)

- Meshtastic's `.proto` files are licensed **GPL-3.0** (JSR and Go package listings, checked 2026-12-11; one Rust crate says "custom", unresolved). Flash is **Apache-2.0**.
- Generating Kotlin from those files and shipping it inside an Apache-2.0 library is a licensing question this plan does not answer.
- Options:
  - **(a) Generate code from the GPL `.proto` files** (for example with Wire). Fastest and most complete, but the licence question stays open.
  - **(b) Hand-write a minimal codec** for only the fields Flash uses, from the public protocol documentation, checked against golden vectors captured from a real radio. No new dependency, and a small surface. Slower if more messages are needed later.
  - **(c) A separate GPL-licensed module or artifact** (`:core:radio-meshtastic`). It stays clean for Flash, but any app that includes it, SigTrack among them, inherits the GPL question.
- **Recommendation:** (b), kept in its own package (`radio/meshtastic/codec`) so it can be replaced. The owner should get legal advice before L1. Nothing is generated or vendored until then.

## 6. Provisioning: the host configures the radio

**`MeshRadioProfile`** is a plain value the host supplies (SigTrack gets it from HQ). It holds:
- **Radio settings:** region, modem preset, frequency slot (set explicitly, so channel names don't move it), and hop limit.
- **Channels:** index, name and key. Index 0 is the shared organisation channel; teams get secondary channels.
- **Role:** `CLIENT`, `CLIENT_MUTE`, `ROUTER` or `ROUTER_LATE`.
- **Position:** broadcast interval, smart broadcast, and GPS mode.
- **Identity:** owner long and short name (from the member's call sign) and the BLE fixed PIN.
- **Alerts:** External Notification on bell characters (buzz and vibrate on alert).
- **Off by default:** MQTT and map reporting (stations only, §11). Public map reporting is always off.
- **Later:** managed mode and admin keys (OD-L6).

**Applying a profile:**
- A pure function `diff(profile, snapshot)` returns the admin writes needed, and is unit-tested without hardware.
- The write sequence is `begin_edit_settings`, the `set_config` / `set_module_config` / `set_channel` / `set_owner` writes, then `commit_edit_settings`. The radio reboots, then Flash reconnects and re-reads to verify.
- Each connect re-checks the settings:
  - drift is re-applied, and the host gets a visible "radio settings corrected" event;
  - a radio with a newer, unknown profile version is never overwritten.
- **Secrets:**
  - Channel keys and the PIN come from the host and are never logged; a key appears in diagnostics only as its fingerprint.
  - They are stored only through the host's secret store, following ADR-190's zero-key-storage rule.
- **The host decides who may provision.** Flash enforces only "local link, authorised radio".

## 7. Positions and the Tactical Radar

- Native `POSITION_APP` packets, from radios and from Flash hosts, feed the same peer-position state Mode 4 designs:
  - fields: node, lat/lon, accuracy, sample time, receive time, hop count and SNR;
  - stale and expired states as in the radio modes plan.
- **GPS sanity filter.** SigTrack's impossible-jump filter (SigTrack ADR-073, `FixSanity`) moves into `:core:radio` (or `:core:common`) and runs per node. It drops a 49 km jump that claims ±10 m and accepts 3 agreeing fixes as recovery.
- **The host can also send its phone's position** through the radio. By default the radio's own GNSS is used, so a dead phone doesn't stop tracking.
- Flash keeps its own node list, not limited to 80 entries, with last-heard time.

## 8. SOS

- **Sending.** Two packets at top priority, repeated with back-off (for example 15 s, 30 s, 60 s, then every 2 min) until the user cancels or a structured acknowledgement arrives:
  - **Native text on the organisation channel.** It starts with the bell character, so radios with External Notification buzz and the Meshtastic app and stations show it. Wording: `SOS <call sign> <lat>,<lon>`.
  - **A structured SOS on the private port**, with an SOS id, so Flash hosts and stations can acknowledge it.
- **Receiving.** The host gets a typed event with sender, position, hops and SNR. It shows its own alert and forwards to its back end (SigTrack: Firestore and HQ).
- **Acknowledgement.** A structured ACK on the private port, carrying the SOS id and who acknowledged it. Stations acknowledge automatically. Phones acknowledge when the user taps "Seen".
- **SOS from a radio alone:** unknown. MESH-B03 checks what the X1 button can send on Meshtastic. If it can't send SOS, record it as a gap; don't fake it.

## 9. Voice messages (ADR-173 amendment of 2026-12-11)

**Scope.**
- Recorded clips, delivered with a delay, and played when they arrive.
- Live digital voice over the radio stays out of scope.
- Hosts keep live PTT on Flash LAN PTT and internet calling. The host's PTT button picks the path; Flash exposes both.

**Codec and framing.**
- Codec2 on the phone. Mode 700C by default (about 87.5 bytes per second of speech); 1200 and 1600 are selectable.
- Each segment header carries the message id, sequence number, segment count, codec mode and duration.
- The receiver reassembles and plays once all segments arrive. It drops the message after a timeout; no partial playback in the first version.

**Airtime estimates** (Semtech time-on-air formula, explicit header, 16-symbol preamble, CR 4/5, about 255-byte LoRa packet; *not measured*):

| Preset | Time per full packet | 3 s clip (about 2 packets) | 10 s clip (about 5 packets) |
|---|---|---|---|
| LongFast (SF11, 250 kHz) | about 2.2 s | about 4.4 s per hop | about 11 s per hop |
| MediumFast (SF9, 250 kHz) | about 0.64 s | about 1.3 s per hop | about 3.2 s per hop |
| ShortFast (SF7, 250 kHz) | about 0.20 s | about 0.4 s per hop | about 1 s per hop |

Each relay hop sends it again on the same channel. On LongFast with 3 hops, a 10 s clip holds the channel for about 30 s and arrives about 15–40 s after release.

**Admission limits.**
- Default 6 s per clip, hard cap 10 s.
- A rate limit per device.
- Team channels only by default, never the organisation channel.
- Refuse or hold voice while the radio reports channel utilisation above a threshold. Start at 25%, then check against the firmware's own limits and the L0 measurements.
- Never delay an SOS behind voice.

**Regional duty-cycle limits** (for example EU 868) are enforced by the firmware, and they can make voice impractical. Record this per region once OD-L4 is answered.

**Dependency.**
- Codec2 is LGPL-2.1, native C: JNI/NDK on Android, and a prebuilt or JNA build on desktop.
- It is a new native dependency. It needs an entry in `gradle/verification-metadata.xml` and a check of its licence with Apache-2.0 when dynamically linked.
- It must be recorded before L5.
- Prior art: the Codec2 Walkie-Talkie Android app (sh123 and M17 Project) sends Codec2 voice through Bluetooth to LoRa modems.

## 10. Airtime and coverage (inputs for the host's deployment, not code)

- **Airtime.** With a few hundred radios, every repeat of every position fills a LongFast channel. The levers are:
  - relays on `ROUTER`;
  - fishermen's radios on `CLIENT_MUTE` where relays are dense enough;
  - smart position broadcast (often when moving, rarely when anchored);
  - a faster preset if relays are close together;
  - separate frequency slots by zone only as a last resort.

  Flash exposes channel utilisation and own TX airtime from `TELEMETRY_APP`, so hosts can show them.
- **Coverage at sea is line of sight** (4/3 earth radius, d ≈ 4.12 (√h1 + √h2) km):

| Relay height | From a radio worn on the body (1.5 m) | From a boat mast (6 m) |
|---|---|---|
| 30 m | about 15 NM | about 18 NM |
| 100 m | about 25 NM | about 28 NM |
| 200 m | about 34 NM | about 37 NM |
| 300 m | about 41 NM | about 44 NM |

Boat to boat: about 5 NM between body-worn radios, and about 11 NM mast to mast. Plan on about 70–80% of these figures. Reaching 40 NM needs relays about 250–300 m above sea level and mast radios on boats that go far out. The built-in Range Test module measures real links in L0.

## 11. Stations (shore and base)

Flash's part is to deliver every received packet to the host. Where the host forwards it (SigTrack: its server, then Firestore) is the host's business. Three station shapes:

1. **Flash desktop host + radio over USB serial.** Uses the same engine; the host forwards to its back end.
2. **Meshtastic MQTT from a Wi-Fi or Ethernet radio to a private broker.** No Flash on the station; the host's server reads the broker. Never use the public broker or public map reporting.
3. **A host phone kept at the station.** The simplest option, and the least robust.

**Relation to Mode 2 (Base Station Relay):** independent. Mode 2 relays Flash chat between LAN and RF. Here, the mesh does the relaying.

## 12. Security

- **Channel key.** It gives confidentiality only among key holders. Anyone with the key can send as any node, and there is no sender authentication.
- **SOS acknowledgements and voice messages.** These need authenticity (who acknowledged, who spoke), so a Flash AEAD layer inside the private-port payload is optional, keyed per team (OD-L3). It costs bytes in a roughly 233-byte packet.
- **Direct messages.** Meshtastic 2.5+ public-key direct messages exist; they are not used in the first version.
- **Keys and logs.**
  - Keys are never logged.
  - Provisioning is local only.
  - Remote admin waits until OD-L6 is decided.
- **Regulatory.** Encrypted traffic on ISM bands is generally allowed, but local law was not researched. The region must match the country (OD-L4). This is not a replacement for marine VHF/DSC or an EPIRB.

## 13. Module shape (proposed)

`:core:radio`, new packages under `radio/meshtastic/`:
- `link`: `PacketLink`, the BLE link on Android, and the serial adapter.
- `codec`: the minimal protobuf codec and portnums.
- `config`: `MeshRadioProfile`, the snapshot, `diff`, and the apply/verify steps.
- `mesh`: `MeshRadio` engine (handshake, node list, priority queue, telemetry).
- `voice`: segmenting, reassembly and admission. The Codec2 binding sits behind an interface.

```kotlin
public interface MeshRadio {
    val state: StateFlow<MeshRadioState>          // disconnected, connecting, syncing, ready(firmware), failed(reason)
    val nodes: StateFlow<List<MeshNode>>          // own list, not capped at 80
    val events: Flow<MeshEvent>                   // Text, Position, Sos, SosAck, Voice, Telemetry, ConfigDrift
    suspend fun sendText(channel: Int, text: String, alert: Boolean = false): SendResult
    suspend fun sendPosition(fix: MeshFix): SendResult
    suspend fun sendSos(sos: MeshSos): SosHandle  // repeats until acked or cancelled
    suspend fun sendVoice(clip: VoiceClip, channel: Int): VoiceSendResult  // may be refused: busy, too long, rate limit
    suspend fun readConfig(): MeshConfigSnapshot
    suspend fun apply(profile: MeshRadioProfile): ApplyResult
}
```

## 14. Phases (each test-first, each its own commit, a build gate when a machine is available)

| Phase | Scope | Needs |
|---|---|---|
| **L0** | Bench and sea test with the stock Meshtastic app: range, button, PIN, channel load (§15). No code | Radios, a boat |
| **L1** | Codec (OD-L1 answered): ToRadio, FromRadio, MeshPacket, Data, Position, User, Telemetry device metrics, Routing, the admin subset. Golden vectors captured from a real radio over serial | OD-L1 |
| **L2** | Links (Android BLE, desktop serial), handshake, node list, connect state machine reused from Plan R §6, minimum firmware check | L1 |
| **L3** | Provisioning: profile, diff, apply, verify, drift events, PIN | L2, OD-L4 |
| **L4** | Positions into the Mode 4 state, the GPS sanity filter, SOS with ack and back-off, native text, priority queue, telemetry | L2 |
| **L5** | Voice messages: Codec2 binding, segments, admission | L4 measurements, Codec2 dependency recorded |
| **L6** | Release (Flash v2.5.0 or later), host integration guide, TEST-BACKLOG entries for every device check | — |

Flash changes are made on a new branch from the release tag SigTrack uses (`v2.4.0`), not on `feature/telegram-audit-p1w2-p2`. SigTrack moves to the release once it is on JitPack (the same route as F-UP and v2.4.0).

## 15. Hardware checks (L0 runs them with the stock app; later phases repeat them through Flash)

| ID | Check | Pass |
|---|---|---|
| MESH-B01 | Flash the X1 with current Meshtastic firmware; record the version | Boots and pairs with the Meshtastic Android app |
| MESH-B02 | Range Test module, boat heading out from a shore relay at a known height | Log of SNR and RSSI against distance, until the link drops |
| MESH-B03 | What the X1 button can send on Meshtastic (single, double, triple and long press) | Recorded; does any press send an alert or position? |
| MESH-B04 | Set one org-wide setting plus 2 team channels from the app; radio A on team 1 relays team 2's traffic between B and C | B and C exchange messages through A; A cannot read them |
| MESH-B05 | Channel utilisation with all available radios at a 1-min position interval for 30 min | Utilisation and airtime figures from telemetry |
| MESH-B06 | BLE PIN behaviour on the screenless X1: default, set a fixed PIN, wrong PIN refused | Recorded |
| MESH-B07 | A bell-character text on a radio with External Notification enabled | The X1 buzzes and vibrates |
| MESH-B08 | Battery life at the chosen position interval | Hours recorded |

## 16. Open decisions

| ID | Question | Recommendation |
|---|---|---|
| OD-L1 | Codec licence route: (a) GPL-generated, (b) hand-written minimal, (c) separate GPL module | (b), after legal advice |
| OD-L2 | Private port number (256–511 range) | Pick one at L1, record it in `docs/protocol.md` |
| OD-L3 | Flash AEAD inside private-port payloads (SOS ack, voice) | Yes for SOS acks; measure the byte cost for voice |
| OD-L4 | Country and region, and the preset to start with | From the owner; LongFast until L0 says otherwise |
| OD-L5 | SOS from radio-only units if the X1 button can't send one | Decide after MESH-B03 |
| OD-L6 | Managed mode and remote admin keys (HQ changes radios over the air) | Later; local provisioning first |
| OD-L7 | Default voice clip length and codec mode | 6 s, 700C; revisit after L0 |

## 17. What SigTrack may move into Flash alongside this (not part of the L phases)

- **The GPS sanity filter** (§7). It moves with L4.
- **SigTrack's live video publishing to Cloudflare Realtime SFU, and its hardware H.264 encoder choice.**
  - Before moving anything, compare with Flash ADR-390 (`hwv1`: phones prefer hardware H.264) and Stream C phase C3 (SFU, blocked on OD-2).
  - If Flash's ADR-390 already covers the encoder choice, SigTrack should switch to Flash's code rather than move its own.
  - The SFU publisher could seed C3.
  - Decided within Stream C, not here.

## 18. Sources (checked 2026-12-11)

- [Meshtastic: MeshTracker X1](https://meshtastic.org/docs/hardware/devices/seeed-studio/sensecap/meshtracker-x1/)
- [Seeed wiki: X1 introduction](https://wiki.seeedstudio.com/meshtracker_x1_intro/)
- [Seeed wiki: get started with Meshtastic](https://wiki.seeedstudio.com/x1_get_started_for_meshtastic/)
- [Hackster: X1 launch](https://www.hackster.io/news/seeed-studio-launches-its-next-gen-tracker-the-sensecap-meshtracker-x1-with-semtech-lr2021-chip-276a9a707db4)
- [Client API](https://meshtastic.org/docs/development/device/client-api/)
- [Integration paths](https://meshtastic.org/docs/development/firmware/integration-paths/)
- [Channels](https://meshtastic.org/docs/configuration/radio/channels/)
- [MQTT module](https://meshtastic.org/docs/configuration/module/mqtt/)
- [Audio module](https://meshtastic.org/docs/configuration/module/audio/) (experimental; ESP32 only; sub-GHz too narrow for continuous audio)
- [Firmware 2.5.13 notes (nRF52 node list of 80)](https://newreleases.io/project/github/meshtastic/firmware/release/v2.5.13.295278b)
- [Meshtastic-Android core/api README](https://raw.githubusercontent.com/meshtastic/Meshtastic-Android/main/core/service/README.md) (the AIDL service is deprecated, so binding to the Meshtastic app is not an option)
- [@meshtastic/protobufs on JSR](https://jsr.io/@meshtastic/protobufs@2.7.26) (GPL-3.0-only)
- [Codec2 Walkie-Talkie](https://github.com/M17-Project/codec2_talkie)
