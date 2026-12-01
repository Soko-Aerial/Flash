# Telegram-fix stream: voice playback (branch `agent/tg-voice`, base `6dbd613a`)

Scope: voice-note playback defects and UX polish across the Android Media3 player, the desktop streaming
WSOLA player and the voice UI (b73f3d16, 6ccc3c2b, 1d998cdf; ADR-370, ADR-372). No device was available:
**nothing here is device-verified.** Shared logs were not edited; this fragment carries every entry for the
integrator to copy.

## Status per finding

| # | Finding | Status | Where |
|---|---|---|---|
| 1 | Android: Media3 keeps `playWhenReady` after `STATE_ENDED`, so a scrub restarts audio | FIXED, tests written (not run, owed) (Robolectric fake models the auto-resume) | `FlashAudioPlayer.android.kt` `updateState`; UI follows the player (`FlashVoicePlaybackController`) |
| 2 | Silent playback failures on both hosts | FIXED, tests written (not run, owed) | `FlashAudioFailure` + `failure()` seam; Android rebuilds the player on retry; desktop classifies by phase; card/row failed state |
| 3 | Desktop EOF waits for `available() == bufferSize` | FIXED, tests written (not run, owed) (stuck-mixer test) | `AudioSink.queuedFrames()` (written vs `longFramePosition`), drain deadline `2 × queued + 500 ms` |
| 4 | Paused/ended desktop note keeps line + file open | FIXED, tests written (not run, owed) | close on Ended; close after 30 s paused idle (resume at the exact frame); `release()` joins the worker ≤ 250 ms |
| 5 | Android permanent `AUDIOFOCUS_GAIN` | FIXED, tests written (not run, owed) | manual `AudioFocusRequest` `GAIN_TRANSIENT`, abandoned on pause and end; `USAGE_MEDIA` kept (see ADR-384) |
| 6 | Desktop position counts accepted, not heard frames | FIXED, tests written (not run, owed) | heard = accepted − queued × media-per-output; comment numbers corrected (8192 frames ≈ 186 ms @44.1 kHz, ≈ 171 ms @48 kHz) |
| 7 | WSOLA 1.5x/2x → 1x skips the correlation search | FIXED; new test failed on the old code (level fell to 1757 of 9000 at 2x/523 Hz) and passed on the new | `StreamingWsola.alignDirectStart` |
| F-a | Shared-content audio row lacks progress/seek/position/speed | DONE, not compiled (reuses card badge, waveform, label, pill, controller) | `FlashSharedContentSheet.SharedAudioRow` |
| F-b | Desktop Ogg/Opus shows a reason | DONE: `OggS` → `UnsupportedFormat` → "Can't play this format on this device" | `openPcmReader` |
| F-c | Speed range honesty | DONE: cycle stays 1x/1.5x/2x; 0.5x/3x documented as unreachable bounds | `FlashAudioPlayback` KDoc, ADR-384 |
| P | Polish (frame-rate playhead, partial fill, scrub lift + haptic + spring, icon morph, pill width, failure shake, rise-in, gating) | DONE, not compiled; design in `docs/ui/voice-message.md` "Revision 2026-12-01" | `FlashVoiceMessageCard.kt` |

Not done / limits:
- The bubble call site (`FlashMessageBubble.kt`, other agents' file) does not pass `animateEntrance`; the
  rise-in therefore plays only when a note turns Downloaded while on screen. Passing
  `animateEntrance = <message is new>` there is a one-line follow-up for whoever owns the bubble.
- No Opus decoder (ADR-372 still holds); Ogg only fails clearly.
- Android `AudioBusy` is reported when focus is refused (e.g. during a call). Delayed focus grants are not
  requested.

## ERROR entries

## ERROR-1079 — A finished Android voice note restarted by itself when scrubbed

### Date
2026-12-01

### Area
Voice playback / Android Media3 / UI state

### Symptoms
After a note played to the end, dragging or tapping its waveform started audio while the card still showed
Play, held no playback claim (a second note did not pause it) and its progress stayed frozen.

### Environment
Code review of `FlashAudioPlayer.android.kt` (Media3 1.6.1); no device.

### Error
```text
No exception. Media3 keeps playWhenReady = true in STATE_ENDED; seekTo() then resumes playback.
```

### Root cause
Two halves. Media3 does not clear `playWhenReady` at `STATE_ENDED`, so a later seek leaves ENDED and plays.
The card kept its own `isPlaying` flag and only sampled the player while that flag was true, so it never
noticed.

### Failed attempts
None.

### Working fix
`updateState` sets `playWhenReady = false` and abandons focus on ENDED. The card and the Shared content row
use `FlashVoicePlaybackController`, which re-reads `playbackState()` after every command (play, pause, seek,
speed) and claims or releases the coordinator key according to what the player reports, so even a player
that resumes by itself is shown playing and can be paused by another note.

### Verification
`AndroidAudioPlayerTest` "scrubbing a finished note does not start audio" (fake ExoPlayer models the
auto-resume); `FlashVoicePlaybackControllerTest` "scrubbing a finished note follows a player that resumes by
itself…" and "…stays paused with the fixed player". Device check `TGFIX-VOICE-01`.

### Related files
- `ui/platform-shims/src/androidMain/.../FlashAudioPlayer.android.kt`
- `ui/chat/src/commonMain/.../FlashVoicePlaybackController.kt`

### Status
OPEN (fixed in code, not device-verified)

## ERROR-1080 — Desktop voice note never ended on a mixer that does not report an empty buffer; 1x return comb-filtered

### Date
2026-12-01

### Area
Voice playback / desktop Java Sound / WSOLA

### Symptoms
(a) On mixers whose `available()` never reaches `bufferSize` the note stayed in Playing at its end, holding
the line. (b) Switching from 1.5x/2x back to 1x produced one hollow, phasey hop.

### Environment
Code review of `FlashAudioPlayer.jvm.kt`, `AudioSink.kt`, `StreamingWsola.kt`; no device.

### Error
```text
(a) No exception: the EOF drain loop waited for available() == bufferSize.
(b) StreamingWsolaTest on the old code: level fell to 1757 of 9000 at speed=2.0 f=523.0 block=1
```

### Root cause
(a) The only end signal was buffer occupancy, which some mixers never report as empty. (b) `emitDirect`
crossfaded the stretched overlap against the unaligned analysis position; tones half a period apart cancel.

### Failed attempts
None.

### Working fix
(a) `AudioSink.queuedFrames()` is `min(occupancy, written − (longFramePosition − base))`, so either signal
can declare the drain done, and the EOF drain has a deadline of `2 × queued + 500 ms` after which the note
ends with an `AUDIO: event=voice_drain_timeout` log line. (b) A switch back to 1x sets `alignPending`; the
first direct emission runs the same correlation search (±6 ms) as the stretched hops before crossfading.

### Verification
`FlashAudioPlayerJvmTest` "a mixer that never reports an empty queue still ends the note";
`StreamingWsolaTest` "returning to 1x from 1_5x and 2x aligns the crossfade instead of comb filtering"
(fails on the old code, passes now) plus the existing direct-return test. Device check `TGFIX-VOICE-04`.

### Related files
- `ui/platform-shims/src/jvmMain/.../AudioSink.kt`, `FlashAudioPlayer.jvm.kt`
- `ui/platform-shims/src/commonMain/.../StreamingWsola.kt`

### Status
OPEN (fixed in code, not device-verified)

## ERROR-1081 — Desktop voice position ran ahead of the sound; failures were silent on both hosts

### Date
2026-12-01

### Area
Voice playback / position / error reporting

### Symptoms
(a) The desktop playhead led the audible sound by up to one mixer buffer (≈ 186 ms at 44.1 kHz) and a pause
landed after the last heard word. (b) A note that could not play (missing file, Ogg/Opus on desktop, no
output device, focus refused) silently returned to Play.

### Environment
Code review; no device.

### Error
```text
No exception surfaced; failures only set FlashAudioPlaybackState.Failed with no reason.
```

### Root cause
(a) The position counted frames accepted by `SourceDataLine.write`, not frames played. The comment's
numbers were also wrong. (b) The player seam had no failure reason and the UI had no failed state.

### Failed attempts
None.

### Working fix
(a) Heard position = accepted media frames − queued output frames × media-per-output, never below the
segment start, published after each write, during the drain and after a pause. (b) `FlashAudioFailure`
(UnsupportedFormat, SourceMissing, OutputUnavailable, AudioBusy, PlaybackError) and `FlashAudioPlayer.failure()`;
Android maps `PlaybackException` codes and rebuilds the player on retry at the failure position; desktop
classifies by the phase that failed; both log `AUDIO: event=voice_playback_failed reason=…` without paths.
The card and row show a Retry badge, the reason, a polite live-region announcement and one shake.

### Verification
`FlashAudioPlayerJvmTest` (heard position lags ≈ 100 ms with 4410 frames queued; Ogg/missing/headless reasons;
retry clears the reason), `AndroidAudioPlayerTest` (failure reason, retry rebuild, SourceMissing mapping,
AudioBusy), `FlashVoicePlaybackControllerTest` (failure shown once, retry clears, mid-play failure).
Device checks `TGFIX-VOICE-02`, `-03`, `-05`.

### Related files
- `ui/platform-shims/src/commonMain/.../FlashAudioPlayer.kt`
- `ui/platform-shims/src/{androidMain,jvmMain}/...`
- `ui/chat/src/commonMain/.../FlashVoiceMessageCard.kt`, `FlashSharedContentSheet.kt`

### Status
OPEN (fixed in code, not device-verified)

## ERROR-1082 — Desktop voice notes held the audio line and file after end and during long pauses; Android held permanent focus

### Date
2026-12-01

### Area
Voice playback / resource lifetime / audio focus

### Symptoms
(a) A finished or paused desktop note kept its `SourceDataLine` and file handle open until the card left the
screen; `release()` returned before the worker closed them. (b) Android requested permanent
`AUDIOFOCUS_GAIN` and kept it while paused, so other apps' music stayed stopped.

### Environment
Code review; Media3 1.6.1 source (`AudioFocusManager`) checked for the focus behaviour; no device.

### Error
```text
No exception.
```

### Root cause
(a) The worker loop parked on pause/end with the session open. (b) Media3's `handleAudioFocus = true` only
accepts `USAGE_MEDIA`/`USAGE_GAME`, maps them to `AUDIOFOCUS_GAIN`, and abandons focus only on idle, release
or a permanent loss, not on pause.

### Failed attempts
None.

### Working fix
(a) Ended closes the line and reader; a pause longer than 30 s closes both and stores the exact frame as a
pending seek so Play resumes there; `release()` interrupts and joins the worker for ≤ 250 ms. (b)
`handleAudioFocus = false` and a manual `AudioFocusRequest` with `AUDIOFOCUS_GAIN_TRANSIENT`, abandoned on
pause and on end; transient loss → PausedTransient and resume on regain, permanent loss → pause.

### Verification
`FlashAudioPlayerJvmTest` (ended closes and replay reopens; idle close resumes at the paused frame; release
joins), `AndroidAudioPlayerTest` (transient request, abandon on pause/end, regain). Device checks
`TGFIX-VOICE-06`, `-07`.

### Related files
- `ui/platform-shims/src/jvmMain/.../FlashAudioPlayer.jvm.kt`
- `ui/platform-shims/src/androidMain/.../FlashAudioPlayer.android.kt`

### Status
OPEN (fixed in code, not device-verified)

## ADR-384 — Voice playback: transient focus, a failure reason, heard position, and the player as UI truth

### Status
ACCEPTED (stream decision, 2026-12-01; amends ADR-370 and ADR-372).

### Title correction
ADR-370's title and first paragraph say Android voice notes use Media3 with `handleAudioFocus = true` and
decide "ended" by duration. Both are stale: the F3 follow-up already moved "ended" to the player's explicit
state, and this ADR moves focus out of Media3. Read ADR-370's title as "Android voice notes play through
Media3" and this ADR for focus and end handling.

### Decision
1. **Android focus.** Media3 handles no focus (`handleAudioFocus = false`). The player requests
   `AUDIOFOCUS_GAIN_TRANSIENT` (`AudioFocusRequest`, `setWillPauseWhenDucked(true)`) on play and abandons it on
   pause and on end. A voice note is short and user-started; transient focus lets the music app resume
   afterwards. `USAGE_MEDIA` / `CONTENT_TYPE_SPEECH` stays: `USAGE_VOICE_COMMUNICATION` would route to the
   earpiece and volume stream of a call, and Media3's own focus handling cannot be used with transient focus.
2. **End.** At `STATE_ENDED` the player clears `playWhenReady` (ERROR-1079).
3. **Failure seam.** `FlashAudioFailure` + `FlashAudioPlayer.failure()` (default `null` for old fakes); `play()`
   after a failure is the retry. Android rebuilds the decoder; desktop reopens.
4. **Desktop position and lifetime.** Position is what was heard; end is decided by written-versus-played
   frames with a deadline; Ended and a 30 s idle pause close the line and file; `release()` joins ≤ 250 ms.
5. **WSOLA.** Returning to 1x aligns the first direct window by correlation, like every stretched hop.
6. **UI.** `FlashVoicePlaybackController` is the one playback state for the card and the Shared content row;
   it re-reads the player after every command. Speeds offered stay 1x/1.5x/2x; `MIN_SPEED 0.5` and
   `MAX_SPEED 3.0` are accepted bounds that no UI path requests.

### Alternatives considered
- Keep Media3 focus and abandon by `stop()` on pause: loses the decoder's position/buffer and still requests
  permanent focus.
- `USAGE_ASSISTANT` or `USAGE_VOICE_COMMUNICATION`: wrong routing/volume stream.
- Desktop end by occupancy only (old): hangs on some mixers.

### Revisit when
Device checks `TGFIX-VOICE-01..08` disagree, or an Opus decoder is verified for desktop.

## Device tests (for `docs/testing/TEST-BACKLOG.md`)

### TGFIX-VOICE-01 - A finished note stays silent when scrubbed (Android)

- **Setup:** Android phone, a chat with two downloaded voice notes.
- **Steps:** Play note A to the end. Drag its waveform to the middle, then tap a spot. Then play it, and while it plays start note B.
- **Pass:** After the end, scrubbing moves the playhead but no audio plays and the badge shows Play; Play resumes from the scrubbed point; starting B pauses A. No `AUDIO:` warning in logcat.
- **Source:** ERROR-1079, ADR-384.
- **Status:** TODO.

### TGFIX-VOICE-02 - Failed playback shows a reason and Retry works (Android and Desktop)

- **Setup:** A downloaded voice note whose file is then deleted from storage; on desktop also an `.ogg` voice note; a device with no audio output (desktop: disable all playback devices).
- **Steps:** Tap Play on each. On the missing-file note restore the file and tap Retry. Enable TalkBack/Narrator for one attempt.
- **Pass:** The badge turns red with a Retry icon and shakes once; the line under the waveform reads "The recording is missing", "Can't play this format on this device" or "No audio output available"; the screen reader announces "Couldn't play…" once; Retry plays after the file is restored. Logs carry `AUDIO: event=voice_playback_failed reason=…` with no file path.
- **Source:** ERROR-1081, ADR-384.
- **Status:** TODO.

### TGFIX-VOICE-03 - Desktop playhead matches the sound

- **Setup:** Windows desktop, a 30 s voice note with distinct words.
- **Steps:** Play; pause right after a word; note the playhead; play again. Repeat at 2x.
- **Pass:** The pause lands on the last heard word (not ~0.2 s later) and Play resumes from there with no skipped audio.
- **Source:** ERROR-1081.
- **Status:** TODO.

### TGFIX-VOICE-04 - Desktop note ends on every output; speed return is clean

- **Setup:** Windows desktop with built-in speakers, a USB or Bluetooth headset; Linux desktop with PulseAudio/PipeWire if available.
- **Steps:** Play a note to the end on each output. Play a note with speech at 2x, switch to 1x mid-word, then 1.5x → 1x.
- **Pass:** Each note reaches Ended within ~0.5 s of its last sound and the badge returns to Play; no `voice_drain_timeout` on a normal mixer (a timeout line on an odd mixer is acceptable); the switch back to 1x has no hollow/phasey moment.
- **Source:** ERROR-1080.
- **Status:** TODO.

### TGFIX-VOICE-05 - Shared content audio row plays, seeks and changes speed

- **Setup:** A chat with three voice notes; open Shared content → Audio.
- **Steps:** Play one, drag its waveform, cycle its speed pill, start another row's note, then go back to the chat and play a note there.
- **Pass:** The row shows a moving waveform fill, a countdown label and the speed pill; seeking and speed work; starting another note (row or bubble) pauses the first.
- **Source:** TGFIX voice F-a, ADR-384.
- **Status:** TODO.

### TGFIX-VOICE-06 - Android voice note gives focus back to music

- **Setup:** Android phone playing music in another app.
- **Steps:** Play a voice note; pause it halfway; resume; let it finish. Then receive a call while a note plays.
- **Pass:** Music pauses (or ducks) while the note plays and resumes when the note pauses and when it ends; during the call the note pauses and resumes after it only if it was paused transiently.
- **Source:** ERROR-1082, ADR-384.
- **Status:** TODO.

### TGFIX-VOICE-07 - Desktop releases the audio device

- **Setup:** Windows desktop; another app that needs exclusive audio (or Windows sound settings "Allow exclusive mode").
- **Steps:** Play a note to the end; check the app no longer holds the device. Play another note, pause, wait 35 s, resume.
- **Pass:** After the end and after the 30 s idle pause the device is free; resume continues at the paused word.
- **Source:** ERROR-1082.
- **Status:** TODO.

### TGFIX-VOICE-08 - Voice card motion and its gating

- **Setup:** Android (HIGH and a LOW/ultra-low device) and desktop; reduce motion off, then on.
- **Steps:** Play a note and watch the playhead; drag the waveform; tap the speed pill; trigger a failure; receive a new voice note while the chat is open.
- **Pass:** The fill moves smoothly at display rate with a partial fill on the bar under the playhead; dragging ticks once, the bar under the finger grows and rises and springs back on release; the pill width morphs; the failure shakes once; the new note's bars rise in left to right once and not again when scrolled back. With reduce motion or ultra-low: the playhead steps every 0.1 s, nothing shakes or rises, and states snap. No dropped frames attributable to the card in a profile.
- **Source:** UI-019 revision 2026-12-01, ADR-384.
- **Status:** TODO.

## Gradle runs (all through `tools\flash-gradle.cmd`; `FLASH_JDK` pointed at `E:\AndroidDev\Gradle\jdks\jetbrains_s_r_o_-21-amd64-windows.2` because the script's default JBR path does not exist on this PC)

1. `:ui:platform-shims:jvmTest --tests *StreamingWsolaTest*` with the **old** `StreamingWsola.kt` — FAILED as
   expected: 14 tests, 1 failed (the new comb-filter test: "level fell to 1757 of 9000 at speed=2.0 f=523.0
   block=1"). Proves finding 7.
2. `:ui:platform-shims:jvmTest` with the WSOLA fix — 125 tests, 1 failed, 1 skipped: the WSOLA tests passed;
   the idle-close test showed the resumed position 1 ms behind the paused one (ms round-trip). Fixed afterwards
   by carrying the exact frame in the idle-close seek — **that fix has not been re-run.**
3. `:ui:platform-shims:jvmTest :ui:platform-shims:testAndroidHostTest` — started, then **stopped** on the
   user's instruction (no more Gradle runs) before any task executed.

### Verification owed (not run)

Per the user's instruction no further build or test was run. Everything below is **not run, owed**:

- `:ui:platform-shims:jvmTest` (idle-close frame fix; all new desktop player tests),
  `:ui:platform-shims:testAndroidHostTest` (Android player rewrite and its new tests — **never compiled**).
- `:ui:chat:jvmTest :ui:chat:testAndroidHostTest` — the new `FlashVoicePlaybackController`,
  `FlashVoicePlaybackControllerTest`, the rewritten card and Shared content row, and the retargeted
  `FlashHotScreenLayoutRegressionTest` guard (end marker now `internal fun FlashVoicePlaybackFrames(`)
  have **never been compiled**.
- `:app:compileDebugKotlin :desktop:compileKotlinJvm`, `:app:lintDebug`.
- Device checks `TGFIX-VOICE-01..08`.

The integrator should run, through the lock:
`toolslash-gradle.cmd :ui:platform-shims:jvmTest :ui:platform-shims:testAndroidHostTest :ui:chat:jvmTest :ui:chat:testAndroidHostTest :app:compileDebugKotlin :desktop:compileKotlinJvm`
before merging, and treat compile errors in the UI commit as expected first-run fallout.
