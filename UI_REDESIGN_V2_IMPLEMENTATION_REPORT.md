# UI Redesign V2 — Landscape DJ Console Implementation Report

Date: 2026-12-25

## 1. Summary

V2 converts WaveSync's DJ console into a landscape-only three-column console with:

- Deck A (38%) · Central Mixer (24%) · Deck B (38%)
- Functional 3D rotary volume knobs for Deck A, Deck B and Master (replacing horizontal volume sliders)
- A live 28-band spectrum analyzer driven by the real final post-limiter stereo master output (replacing the simple peak meter)
- A fully opaque `#14181F` EQ & Effects overlay with strong contrast, `#2A313D` borders and adaptive multi-column layout
- A compact landscape layout that keeps decks, transport, waveform, crossfader, recorder and effects controls visible without a portrait fallback

All prior audio behavior (dual independent decks, simultaneous playback, transport/seek, per-deck volume, 3-band EQ, filter/echo/reverb/flanger, crossfader, master volume, limiter, recording/WAV export, waveform generation, library/playlists, background playback notification, Bluetooth route recovery) remains wired to the existing controllers. No new dependencies were added.

## 2. Files Modified / Added

### Native audio & JNI

| File | Change |
| --- | --- |
| `app/src/main/cpp/AudioMixerEngine.h` | Added `readSpectrumSamples(float*, size_t)` and preallocated `spectrumBuffer_` (`1 << 14` floats, separate from the recording ring). |
| `app/src/main/cpp/AudioMixerEngine.cpp` | Added consumer read method; `onAudioReady` now always copies final stereo frames after limiter/clamp into the SPSC spectrum ring when the stream is stereo. No FFT, locks or allocations in the callback. |
| `app/src/main/cpp/native-lib.cpp` | Added JNI `NativeAudioEngine.readMasterSpectrumSamples(jfloatArray, jint)`. Existing peak/limiter or other JNI exports remain unchanged. |
| `app/src/main/java/com/wavesync/app/audio/NativeAudioEngine.kt` | Added `readMasterSpectrumSamples` external declaration; existing `getMasterPeakLevel` kept for compatibility. |
| `app/src/main/java/com/wavesync/app/audio/DeckController.kt` | Exposed `readMasterSpectrumSamples(dest, maxSamples)` wrapper. |

### Spectrum analysis & state

| File | Change |
| --- | --- |
| `app/src/main/java/com/wavesync/app/audio/SpectrumAnalyzer.kt` | **New.** Pure-Kotlin real-FFT analyzer: 2048-point FFT, precomputed bit-reversal indices, Hann window and sin/cos tables; 28 logarithmically spaced bands from 40 Hz to 16 kHz at 44100 Hz; dB normalization; attack/release smoothing; peak hold + decay; preallocated arrays; `SpectrumFrame` snapshot type. |
| `app/src/main/java/com/wavesync/app/audio/MasterSpectrum.kt` | **New.** `MasterSpectrumState` Compose state holder and `MasterSpectrumSampler` that drains the native ring into preallocated buffers on a background dispatcher; skips FFT and feeds smoothed silence when no deck is playing. |
| `app/src/main/java/com/wavesync/app/service/WaveSyncDeckManager.kt` | Creates the sampler/state and exposes `masterSpectrumState` and `sampleMasterSpectrum(active)`. |
| `app/src/main/java/com/wavesync/app/MainActivity.kt` | Replaced the peak-level polling loop with a ~30 Hz `Dispatchers.Default` loop that drains/analyzes the final mix and publishes frames plus limiter state to Compose. |

### UI & theme

| File | Change |
| --- | --- |
| `app/src/main/AndroidManifest.xml` | Locked `MainActivity` to `sensorLandscape` and added the Android 16+ `PROPERTY_COMPAT_ALLOW_ORIENTATION_OVERRIDE` compatibility property. |
| `app/src/main/java/com/wavesync/app/ui/WaveSyncApp.kt` | Replaced `peakLevel` threading with `spectrumState`; replaced the top-bar glass popup panel with an opaque `Surface`/`Border` menu. |
| `app/src/main/java/com/wavesync/app/ui/theme/Color.kt` | Added palette-derived spectrum tokens and removed translucent `GlassTint`/`GlassBorder`; opaque `Surface` remains `#14181F`. |
| `app/src/main/java/com/wavesync/app/ui/components/ConsolePrimitives.kt` | Removed `GlassPanel`; parameterized `VerticalEqFader` width/height; reduced crossfader height to 50 dp; raised FX slider touch height to 42 dp. |
| `app/src/main/java/com/wavesync/app/ui/components/RotaryKnob.kt` | **New.** 3D rotary `VolumeKnob` control with Canvas rendering, angular drag/tap, and accessibility semantics. |
| `app/src/main/java/com/wavesync/app/ui/console/ConsoleScreen.kt` | Removed portrait branching; locked to a 38/24/38 landscape row with compact padding; passes spectrum state to mixer; keeps opaque effects overlay over console content. |
| `app/src/main/java/com/wavesync/app/ui/console/DeckCard.kt` | Rewritten compact landscape deck card: deck badge/status, track title/artist, position/duration, 3D volume knob, waveform seek, active FX chips, FX/EQ trigger, transport controls. |
| `app/src/main/java/com/wavesync/app/ui/console/CentralMixer.kt` | Rewritten compact mixer: limiter indicator, Master 3D knob, spectrum panel, prominent A/B crossfader, compact recording status/duration/buttons. |
| `app/src/main/java/com/wavesync/app/ui/console/SpectrumView.kt` | **New.** 28-bar Canvas spectrum view with bass/mid/treble separators and labels, cyan/light-cyan bars, warm hot-bar/peak accents, peak caps, and draw-phase state read. |
| `app/src/main/java/com/wavesync/app/ui/console/DeckEffectsPanel.kt` | Fully opaque surface and borders; responsive header; vertically scrollable adaptive 5/4/2/1-column layout; EQ faders, effect switches, parameters, Reset EQ/Reset Effects. |

### Tests

| File | Change |
| --- | --- |
| `app/src/test/java/com/wavesync/app/SpectrumAnalyzerTest.kt` | **New.** 5 unit tests: silence produces zeros, 1 kHz tone dominates mid band, 80 Hz/8 kHz map to bass/treble, decay after silence, attack smoothing rises. |

## 3. Layout

`ConsoleScreen` is now always a landscape `Row` with no portrait/stacked path:

```
Deck A (38%)  |  Central Mixer (24%)  |  Deck B (38%)
```

- `MainActivity` is locked to `sensorLandscape` in the manifest.
- Outer console padding is 4 dp, inter-column gap 4–6 dp, and each card fills the available height.
- Deck cards use `BoxWithConstraints`; in short/narrow landscape space they reduce paddings/gaps, knob size (52 dp dense, 64 dp otherwise), and play-button size.
- Deck structure: header (badge, label, state dot/text, 44 dp FX/EQ button) → track info/position/FX chips + volume knob row → flexible waveform (`weight(1f)`) → 44 dp transport row.
- Central mixer: header with limiter status → flexible row with Master knob and spectrum analyzer → A / CROSSFADER / B labels and crossfader → recording status/duration and three 40–44 dp recording buttons arranged `SpaceEvenly`.
- Both decks share identical layout code and independent controller state, using Deck A `#22D3EE` and Deck B `#FB923C`.

## 4. 3D Rotary Knob Implementation

File: `app/src/main/java/com/wavesync/app/ui/components/RotaryKnob.kt`

- Compose `Canvas` rendering:
  - 270° arc track (`#2A313D`) with an accent progress arc from the current value
  - Dark graphite/metallic radial-gradient body, outer rim border, subtle drop shadow
  - Top-left inner highlight arc and bottom-right inner shadow arc
  - Recessed radial-gradient center cap
  - Visible white rotary indicator from cap to rim, rotated from −135° to +135°
- Interaction:
  - Touch/drag angularly around the knob using `atan2`; a tap away from the centre jumps to the touched angle and continues dragging smoothly
  - Shortest-angle delta handling prevents wrap jumps (e.g. across the bottom gap)
  - Values clamp to `0f..1f` and invoke the deck's `updateVolume` or manager's `updateMasterVolume`
- Accessibility:
  - `contentDescription` per knob
  - `stateDescription` percentage
  - `ProgressBarRangeInfo`
  - `setProgress` accessibility action
- Display: numeric percentage readout in monospace accent color under each knob.
- Deck A, Deck B and Master use the same reusable composable with different accents/sizes.

## 5. Spectrum Architecture

```
Oboe onAudioReady (audio thread)
  └─ final stereo output after master gain + limiter + clamp
       └─ SpscRingBuffer spectrumBuffer_ (preallocated 16,384 floats = 8,192 stereo frames)
            ▲ lock-free, no allocation / FFT / locking in callback
            │
MainActivity LaunchedEffect (~30 Hz input polling, ~30 fps UI)
  └─ withContext(Dispatchers.Default)
       └─ MasterSpectrumSampler.sample(active)
            ├─ readMasterSpectrumSamples (JNI) drains ring
            ├─ SpectrumAnalyzer (2048-pt FFT, Hann, 28 log bands 40 Hz–16 kHz)
            └─ when inactive: FFT skipped, smoothing decays to silence
  └─ MasterSpectrumState.update(SpectrumFrame) on main
       └─ SpectrumView Canvas reads state.frame inside draw phase
```

- **Real data only:** bars derive from actual post-limiter final mixed output; no random/fake data.
- **Callback safety:** callback only performs a bounded copy into the existing lock-free `SpscRingBuffer`; if the consumer stalls, new frames are dropped rather than blocking the audio thread.
- **Performance:** FFT window/table/bit-reversal and working arrays are precomputed/preallocated in `SpectrumAnalyzer`; only two 28-float immutable snapshots are allocated per UI frame. Background analysis uses `Dispatchers.Default`.
- **Compose efficiency:** the `SpectrumFrame` state is read inside the Canvas draw lambda, so updates invalidate drawing rather than recomposing the whole console. Equal frames (e.g. silence) are not republished.
- **Visuals:** 28 vertical rounded bars, subtle horizontal guides, bass/mid/treble dividers and labels, peak-hold caps, cyan bass (`#22D3EE`), lighter cyan mid blend, warm `#FB923C` accents for hot bars/high peaks. All colors derive from `WaveSyncColors`.
- **Compatibility:** existing native `getMasterPeakLevel` remains available; the limiter indicator continues polling `isMasterLimiterActive`.

## 6. Opaque EQ/FX Panel and Transparency Fix

File: `app/src/main/java/com/wavesync/app/ui/console/DeckEffectsPanel.kt`

- **Removed glassmorphism:** `GlassPanel`, `GlassTint` and `GlassBorder` were removed from the UI/theme. The effects overlay panel is now a solid opaque `WaveSyncColors.Surface` (`#14181F`) with `#2A313D` borders; the top-bar menu was also converted to an opaque Surface menu.
- The panel fills the console area above decks/mixer; its inner card sections use opaque `Elevated` (`#1E242E`), borders and high-contrast text.
- Header: deck badge/title, `RESET EQ`, `RESET EFFECTS`, 44 dp close; stacks controls cleanly on narrow widths.
- Body is vertically scrollable with adaptive columns:
  - ≥720 dp: 5 columns (EQ, Filter, Echo, Reverb, Flanger)
  - ≥540 dp: 4 columns (EQ + Filter in first column)
  - ≥400 dp: 2 columns
  - below: 1 column
- Sections:
  - 3-band EQ Low/Mid/High vertical draggable faders (±12 dB) with `+x.x` dB readouts, state semantics and 0 dB center marker
  - Filter: enable switch, LP/HP mode chips, cutoff slider
  - Echo: enable switch, delay (ms), feedback, mix
  - Reverb: enable switch, room, decay, mix
  - Flanger: enable switch, rate (Hz), depth, mix
- Each effect has an independent enable switch backed by the existing deck controller state; settings persist while the panel is closed.

## 7. Controls Verification (Code-Level)

| Requirement | Status |
| --- | --- |
| Landscape lock / no portrait stack | Manifest `sensorLandscape`; portrait branch removed from `ConsoleScreen`. |
| 38/24/38 layout | Weights `0.38f`, `0.24f`, `0.38f`. |
| Deck identity, status, title, artist, time | Present in `DeckCard`, bound to deck state and waveform selection. |
| Play/Pause/Resume/Stop, skip, seek | Wired to deck methods; waveform seek retained; transport buttons disabled when not applicable. |
| Deck & Master 3D knobs | `VolumeKnob` wired to `deck.updateVolume` / `WaveSyncDeckManager.updateMasterVolume`. |
| 3-band EQ + effects | Existing deck controller methods retained; switches/sliders wired. |
| Crossfader | Wired to `WaveSyncDeckManager.updateCrossfader`; A/B labels added. |
| Limiter | Indicator driven by native `isMasterLimiterActive`. |
| Recording | Start/pause/resume/stop controls of previous UI preserved (existing wiring); status, duration, error/dropped-frame text shown. |
| Spectrum | Real final-mix data path from native post-limiter output through JNI, background FFT, Compose Canvas. |
| Active FX indicators | Deck header shows chips for active filter/echo/reverb/flanger/non-flat EQ. |
| Existing functionality | No controller/native DSP/recording/media/playlist behavior changed beyond the additive spectrum tap and JNI read method. |

## 8. Test, Build & Lint Results

Commands run (PowerShell, workspace `C:\AndroidProjects\WaveSync`):

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug lintDebug --console=plain
```

Result:

- **BUILD SUCCESSFUL**
- Unit tests: **41 passed, 0 failed, 0 errors, 0 skipped**
  - `SpectrumAnalyzerTest`: 5 passed
  - Existing suites (library/sort, effects params, example, mixer math, waveform, WAV recording): 36 passed
- `assembleDebug`: completed successfully, including CMake native builds for all four ABIs (`arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`)
- `lintDebug`: **0 errors**, 28 warnings + 1 hint. Remaining findings are pre-existing dependency/version/unused-resource/obsolete-SDK suggestions plus:
  - 1 new `DiscouragedApi` warning about fixed screen orientation on Android 16+ (intentional V2 landscape requirement; Android 16+ compatibility property added to manifest)
  - Existing `RedundantLabel`, `AutoboxingStateCreation`, `UseKtx`, `ObsoleteSdkInt`, unused colors, dependency update suggestions

No temporary log files were left in the workspace.

## 9. Limitations / Notes

- **No device or emulator testing was run in this environment**; layout sizing, touch ergonomics, knob drag feel, spectrum rendering, audio callback timing and recording behavior are verified by build/unit tests and code review only. On-device verification across phone aspect ratios and Bluetooth routes is recommended.
- **Spectrum analyzer tuning:** FFT size 2048 at 44.1 kHz gives a window of ~46 ms and frequency resolution ~21.5 Hz; low bands use one or more FFT bins, and the 28-band mapping is fixed to the existing 44.1 kHz stream rate. If the stream rate changes, `SpectrumAnalyzer` accepts a sample rate parameter but the native ring/stream configuration would need matching review.
- **No native C++ unit tests or benchmark** were added for the ring buffer tap; native code is compiled for all ABIs by `assembleDebug`. The analyzer itself has Kotlin unit tests.
- **Idle polling:** the spectrum sampling loop continues at ~30 Hz while the Activity is alive, draining the ring and decaying bars when both decks are idle; it skips FFT in that state. Polling stops with the Activity lifecycle, while background playback/notification continues unaffected.
- **Orientation:** fixed `sensorLandscape` is honored on the current target/min SDK and via the Android 16+ compatibility property; future Android releases may further restrict orientation overrides on large screens by platform policy.
- **Top bar / navigation:** the EQ/FX overlay covers the console content area (decks, mixer, transport) while the app's top bar and bottom navigation remain outside it, consistent with the console's navigation structure.
