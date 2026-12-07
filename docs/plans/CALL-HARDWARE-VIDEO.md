# Call hardware video: what each platform can encode on the GPU, and the plan

Status: **PARTLY BUILT 2026-12-05** (ADR-390: Android-to-Android H.264 preference). The desktop half is **PROPOSED**:
it needs the vendored WebRTC fork upgraded. Nothing in this document is device-verified.

**2026-12-05: H3–H5 and the §3 questions are ON HOLD by owner decision, parked as FO-36 in `docs/FUTURE-OPTIMIZATION.md`.**

Source of the facts below: a research pass on 2026-12-05 that inspected the Maven Central jars with `javap` and a
string scan of the native DLLs. The labels follow the AGENTS.md §13 rule: *verified*, *reported* or *estimate*.

## 1. Where we are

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
- **The `CallSdp.enforceVp8Only` KDoc is stale.** It says `openh264.dll` and `dav1d.dll` are not bundled, which was written
  against 0.17.0. The 0.19.0 DLL links both. Why the desktop video was black on 0.19.0 is therefore **unproven** and needs a
  runtime test before VP8-only is relaxed for the desktop.
- **OpenH264 licence.** *Verified* at https://www.openh264.org/BINARY_LICENSE.txt: Cisco's MPEG LA coverage applies only to
  Cisco's own binary, downloaded separately to the user's device. The OpenH264 statically linked into webrtc-java gets **no**
  Cisco patent cover. That is a question for the owner before the desktop negotiates H.264 by default.
- **Field trials in 0.19.0.** `WebRTC-VP8-*`, `WebRTC-Video-BalancedDegradationSettings` and others are present, but none is a
  documented VP8 speed control. A gain of no more than a few per cent is an *estimate*, not measured.

## 2. Plan

| Step | What | Effort (estimate) | Status |
|---|---|---|---|
| H1 | Android ↔ Android H.264 first (`hwv1`, `CallSdp.applyCodecPolicy`) | — | **BUILT** (ADR-390), `CALLHW-01/02` owed |
| H2 | Desktop 540p24 default, 1:1 load governor, renderer and preview fixes, Android capture size | — | **BUILT** (ADR-390), `CALLHW-03..06` owed |
| H3 | Runtime test: does a 0.19.0 desktop decode a phone's H.264 (the black-video question)? | 0.5 day + devices | PROPOSED |
| H4 | Upgrade the fork to webrtc-java 1.0.2, build the factory with `HardwareVideoEncoderFactory`/`HardwareVideoDecoderFactory`, set `degradationPreference = MAINTAIN_FRAMERATE`/`BALANCED` and `VideoContentHint` | 3–6 days + devices | PROPOSED; needs an owner decision (fork API changes in `MODIFICATIONS.md`, and 1.0.2 removes 17 TLS roots, which affects `turns:`) |
| H5 | After H4: the desktop advertises `hwv1` when `getHardwareCodecs()` is not empty, and `enforceVp8Only` becomes the fallback for legs where it is absent | 1 day | PROPOSED |
| — | Home-made Media Foundation MFT encoder through JNA | 3–6 weeks | **REJECTED**: H4 provides it |

## 3. Owner questions

1. May the desktop negotiate H.264 using the OpenH264 statically linked into webrtc-java, without Cisco patent cover? If
   not, the desktop's H.264 must come only from the GPU encoders after H4.
2. Approve H4 (upgrade the vendored webrtc-java from 0.19.0 to 1.0.2)?
