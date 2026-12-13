# Call hardware video: what each platform can encode on the GPU, and the plan

**2026-12-13 — H4 and H5 wired with GPU-only H.264 (ADR-403).** Desktop uses webrtc-java 1.0.2.
The stock Linux and Windows encoder can fall back to OpenH264, so Flash currently sends VP8.
The policy and native loopbacks were tested on Linux. No production GPU H.264 or CPU gain is claimed.

The 2026-12-05 hold (FO-36) was lifted for H3 and subsequently H4/H5. See §3 for the owner decisions,
§4 for the 0.19.0 baseline and TURN roots, and §5 for the implementation.

Source of the facts below: a research pass on 2026-12-05 that inspected the Maven Central jars with `javap` and a
string scan of the native DLLs. The labels follow the AGENTS.md §13 rule: *verified*, *reported* or *estimate*.

## 1. Baseline before H4 (2026-12-05)

| Platform | WebRTC | Video encoders available | What Flash negotiates |
|---|---|---|---|
| Android | libwebrtc via webrtc-kmp, `DefaultVideoEncoderFactory` (HW + SW fallback) | MediaCodec H.264 (most SoCs; the libwebrtc allowlist), VP8 HW on some, SW VP8/VP9/AV1 | Before ADR-390: VP8 only, always in software. **Now:** H.264 first on a leg between two phones that both advertise `hwv1`; VP8 otherwise. |
| Windows/Linux desktop | webrtc-java **0.19.0** | Software only: libvpx VP8/VP9, **OpenH264** encode and FFmpeg H.264 decode are linked into the DLL (*verified*, string scan), dav1d AV1 decode | VP8 only (`enforceVp8Only`), 540p24 by default since ADR-390. |

### Facts (checked 2026-12-05)

- **0.19.0 has no codec factory hook.** *Verified* with `javap`: the `PeerConnectionFactory` constructors take only
  AudioProcessing, an audio device module, or a `Map<String,String>` of field trials. There is no
  `media.video.codec` package.
- **0.20.0 (16 Oct 2026) adds hardware factories.** *Verified* in the release notes
  (https://github.com/devopvoid/webrtc-java/releases/tag/v0.20.0). They are a hardware video encoder factory with Media
  Foundation H.264, an MF decoder factory, NVENC H.264 on Windows/Linux, and custom video codec factories.
- **Releases on Maven Central:** 0.20.0, 1.0.0, 1.0.1 and **1.0.2 (27 Nov 2026)**, each with a `windows-x86_64` native jar.
  *Verified* at https://repo1.maven.org/maven2/dev/onvoid/webrtc/webrtc-java/.
- **1.0.2 API.** *Verified* with `javap`:
  - `PeerConnectionFactory.builder().setVideoEncoderFactory(..).setVideoDecoderFactory(..)`
  - `HardwareVideoEncoderFactory.getHardwareCodecs()`
  - `RTCRtpSendParameters.degradationPreference` and `VideoContentHint` (0.19.0 lacks both)
- **1.0.2 native DLL.** *Verified* by string scan: it contains `MFTEnumEx`, `NvEncodeAPICreateInstance` / `nvEncodeAPI64.dll`
  and the `HardwareVideoEncoderFactory` JNI entry. Media Foundation is the path that covers Intel and AMD encoders; there is no
  separate QSV or AMF code.
- **Codec coverage in 1.0.2.** *Reported* in https://jrtc.dev/guide/advanced/video-codecs:
  - Hardware is opt-in; the defaults are the software factories.
  - MF encodes H.264.
  - MF/DXVA decodes H.264 on any GPU.
  - A failure falls back NVENC → MF → software at the next keyframe.
- **The old `CallSdp.enforceVp8Only` KDoc was stale (corrected in H3).** The missing-DLL explanation dates to
  Windows 0.17.0 (ERROR-065). The 0.19.0 DLL links OpenH264 and dav1d. Reproduction with a phone remains open (§4).
- **OpenH264 licence.** *Verified* at https://www.openh264.org/BINARY_LICENSE.txt: Cisco's MPEG LA coverage applies only to
  Cisco's own binary, downloaded separately to the user's device. The OpenH264 statically linked into webrtc-java gets **no**
  Cisco patent cover. See the owner's decision in §3.
- **Field trials in 0.19.0.** `WebRTC-VP8-*`, `WebRTC-Video-BalancedDegradationSettings` and others are present, but none is a
  documented VP8 speed control. A gain of no more than a few per cent is an *estimate*, not measured.

## 2. Plan

| Step | What | Effort (estimate) | Status |
|---|---|---|---|
| H1 | Android ↔ Android H.264 first (`hwv1`, `CallSdp.applyCodecPolicy`) | — | **BUILT** (ADR-390), `CALLHW-01/02` owed |
| H2 | Desktop 540p24 default, 1:1 load governor, renderer and preview fixes, Android capture size | — | **BUILT** (ADR-390), `CALLHW-03..06` owed |
| H3 | Runtime test: does a 0.19.0 desktop decode a phone's H.264 (the black-video question)? | 0.5 day + devices | Linux synthetic pass (EXP-151), Windows and phone pending (CALLHW-07/08) |
| H4 | Upgrade the fork to webrtc-java 1.0.2, build the factory with `HardwareVideoEncoderFactory`/`HardwareVideoDecoderFactory`, set `degradationPreference = MAINTAIN_FRAMERATE`/`BALANCED` and `VideoContentHint` | 3–6 days + devices | BUILT, see §4 for TLS and §5 for checks |
| H5 | Advertise `hwv1` only for eligible GPU H.264. Otherwise retain `enforceVp8Only` | 1 day | Gate built. Stock 1.0.2 fails GPU exclusivity (§5) |
| — | Home-made Media Foundation MFT encoder through JNA | 3–6 weeks | **REJECTED**: H4 provides it |

## 3. Owner questions and answers (2026-12-13)

1. May the desktop negotiate H.264 using the OpenH264 statically linked into webrtc-java, without Cisco patent cover? If
   not, the desktop's H.264 must come only from the GPU encoders after H4.
2. Approve H4 (upgrade the vendored webrtc-java from 0.19.0 to 1.0.2)?

**Q1 answered** — GPU-only desktop H.264 encoding. Do not allow the statically linked OpenH264
fallback in desktop calls. Retain VP8 wherever hardware-only operation cannot be guaranteed.

**Q2 answered** — Approved H4 and H5, including 1.0.2 and its verification metadata.

## 4. H3 implementation log (2026-12-13, dev base `28b0c129`)

### Desktop decode

**Verified on Fedora 45 x86_64.** The pinned 0.19.0 native stack decoded H.264 Baseline (`42001f`) and
Constrained Baseline (`42e01f`) in packetization mode 1. Both reported FFmpeg. `DesktopH264LoopbackTest`
requires changing decoded luma on the receiving track and resolves the inbound RTP codec by ID. See EXP-151
for the setup. This excludes a blanket claim that 0.19.0 lacks H.264 decode. Windows, phone-originated
bitstreams and the displayed picture still need CALLHW-07/08. Production negotiation stays VP8 on desktop.

### Cloudflare TURN over TLS

**Verified for the observed chain.** [Cloudflare lists TCP 443 for TURN over TLS](https://developers.cloudflare.com/realtime/turn/).
The [1.0.2 release notes](https://github.com/devopvoid/webrtc-java/releases/tag/v1.0.2) report 17 root removals.
SNI and hostname verification at `turn.cloudflare.com:443` returned the following certificates in wire order.
These SHA-256 fingerprints identify the sample, not application pins.

| Certificate | DER SHA-256 |
|---|---|
| turn.cloudflare.com (valid 2026-11-13 to 2027-02-11) | `520c44a31091a363747eb4f56ad92b70475bd002bcd5428d42059dd5a3c2d1bc` |
| WE1 | `1dfc1605fbad358d8bc844f76d15203fac9ca5c1a79fd4857ffaf2864fbebf96` |
| GTS Root R4 signed by GlobalSign Root CA | `76b27b80a58027dc3cf1da68dac17010ed93997d0b603e2fadbe85012493b5a7` |
| Self-signed GTS Root R4 in both binaries, local trust anchor | `349dfa4058c5e263123b398ae795573c4e1313c83fe68f93556cd5e8031b3c7d` |

The peer sent a cross-signed R4. **The removed GlobalSign root is unnecessary for this chain.** OpenSSL built
`turn.cloudflare.com → WE1 → GTS Root R4` using each binary's self-signed R4 alone. TLS 1.2 and 1.3 both
passed live with each anchor. These are Linux OpenSSL checks against the Linux and Windows trust material.
Recheck after rotations and test actual WebRTC relay allocation on both OSes (CALLHW-09).

Reproduction and evidence (EXP-151)

- Extract the SO and DLL from the [Maven Central 1.0.2 classifiers](https://repo.maven.apache.org/maven2/dev/onvoid/webrtc/webrtc-java/1.0.2/).
  Scan for DER v3 certificates, parse their sequence lengths and X.509 subjects/issuers, and compare SHA-256
  of self-issued DER. Found 36 in 0.19.0 Linux and the same 21 in both 1.0.2 binaries (17 gone, 2 added).
- Export the R4 matching the above digest from each binary as `r4.pem`. Check its self-signature with
  `openssl verify -check_ss_sig -trusted r4.pem r4.pem`. Run the command below with each anchor, then repeat
  with `-tls1_3`. No credentials required.

```sh
openssl s_client -connect turn.cloudflare.com:443 -servername turn.cloudflare.com \
  -verify_hostname turn.cloudflare.com -verify_return_error -no-CApath -no-CAstore \
  -CAfile r4.pem -showcerts -tls1_2 </dev/null
```

### H4/H5 preparation only

- **Verified** with `javap` on 1.0.2. The builder accepts the ADM, audio processing and both video factories.
  `RTCRtpSendParameters.degradationPreference` and `VideoTrack.setContentHint` exist. The native jars contain
  hardware factory JNI symbols, NVENC on both, VA-API on Linux and Media Foundation on Windows. No GPU was exercised.
- **Reported** by [HardwareVideoEncoderFactory at v1.0.2](https://github.com/devopvoid/webrtc-java/blob/v1.0.2/webrtc/src/main/java/dev/onvoid/webrtc/media/video/codec/HardwareVideoEncoderFactory.java)
  and checked in the Maven sources jar. The factory can switch to software on startup or midstream failure.
  A nonempty hardware list may describe another codec. Even an H.264 entry cannot guarantee GPU-only operation.
  For GPU-only Q1, keep VP8 until a path that prevents software H.264 fallback is demonstrated. Outbound
  `powerEfficientEncoder` is evidence after startup, not enforcement.
- All 69 explicitly imported webrtc-java types surveyed in the fork, calling, call UI and desktop JVM main
  sources exist in 1.0.2. The public member comparison found `Logging.logThreads(boolean)` removed (unused).
  This inspection does not establish source or runtime compatibility, especially C3 frame transforms.

Original H3 next steps (superseded by §5)

1. Record both §3 answers before H4/H5. Run the remaining H3 device checks in an owner-authorized session.
2. If approved, align the fork catalog, `core/calling/build.gradle.kts` test classifier and `desktop/build.gradle.kts`
   runtime classifier. Verify both native artifacts, API and POMs including the parent in Gradle metadata.
   Preserve ADR-103 publication and document changes in `MODIFICATIONS.md`.
3. Verify the approved fallback policy, C3 E2EE and TURN relay before enabling desktop `hwv1`. Keep VP8 for
   ineligible legs. Run fork, calling (JVM and Android host) and desktop suites separately under the build lock.

## 5. H4/H5 implementation log (2026-12-13)

**Verified on Linux.** The fork uses the 1.0.2 builder with the existing audio module, audio processing,
hardware decoder and a restricted hardware encoder factory. Both the application and calling JVM tests
use matching native classifiers. The verification XML pins both x86_64 jars, the API and both POMs.
The offline desktop notices now come from the verified jar. Android keeps its M125 notices and dependency.

`WebRtc.supportsHardwareH264` supplies one decision for HELLO and the built-in coordinator. The probe
does not open capture devices. `DesktopVideoCodecs` requires a nonempty hardware list, a common mode 1
profile (`42001f` or `42e01f`), and proof the default encoder list contains VP8 and no H.264. It filters
sender capabilities and rejects disallowed creation requests. VP8 remains available. See ADR-403 for the
[1.0.2 fallback implementation](https://github.com/devopvoid/webrtc-java/blob/v1.0.2/webrtc-jni/src/main/cpp/src/media/video/codec/HardwareVideoEncoderFactory.cpp)
and the reason to reject a nonempty list as the sole criterion.

The local GPU probe returned `[H264, H265]` and `hwv1=false`. The production factory had VP8 and no H.264
sender. Synthetic pictures changed at the receiver over VP8. A separate native loopback exercised the C3
sender and receiver transformers with a test epoch key. Both reported OK and decoded content matched.
The H3 diagnostic deliberately uses a separate raw test factory. It does not change application policy.

Camera and share tracks use MOTION and DETAIL. RTP tuning sets camera frame-rate priority, preserves
it across load retunes, keeps screen resolution when requested and restores BALANCED when a share ends
without an explicit preference. The new priority fields follow existing audio and video tuning requests.
Missing receive-only transceivers are now created on the JVM (ERROR-1147). See `third_party/webrtc-kmp/MODIFICATIONS.md`.

### Remaining

1. Run CALLHW-07..11 and UXB-09 with physical peers and the correct builds. Include an authenticated
   TURN TLS relay on the upgraded stack. H3's OpenSSL checks do not cover allocation.
2. Evaluate a native backend that prevents software H.264 encoding before enabling that codec on desktop.
   Verify the exact published binaries, platform notices and TLS trust again for any replacement.
3. Run CALLHW-12, including forced hardware failure, before claiming GPU-only H.264 or measuring its gains.
