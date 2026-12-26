# Changelog

All notable changes to this app. Versions follow [Semantic Versioning](https://semver.org/).

## [Unreleased]

## [3.0.1] - 2026-12-26

### Fixed

- Keep Settings and Preset List controls inside the visible area around screen cutouts, TV overscan, and the keyboard. Restore slide-and-fade panel animations on Android TV.
- Show Cast before any receiver is found so Wireless Display and MilkDrop Live discovery can start independently of Google Cast.

### Changed

- Clarify the four-tap composite shader matcher names without changing rendering.

## [3.0.0] - 2026-12-24

### Signing

- Sign published APKs with one permanent key, registered to `com.milkdrop.visualizer` for
  Android developer verification. Updating from 2.2.0 or earlier requires uninstalling the
  old app once, because those versions were signed with different keys. The `MilkDropApp`
  folder is kept, but the app's settings are reset.

### Wavluent interface

- Add a first-run welcome card with gestures, pack download links, and folder setup for
  presets, textures, and optional BeatDrop `.bdtrans` transitions. Follow it with a
  Wavluent introduction that explains layouts, themes, contrast, and custom fonts.
  Provide a separate reference under **Settings → Controls help**.
- Add a `.ttf` and `.otf` font picker below **Colors and contrast** on the main Settings screen.
  Apply the font immediately, keep it across launches, and offer **Reset to system font**.
- Center the display-only preset title while controls are hidden and align it to
  the start edge when they appear. Animate the alignment and lock only during a
  preset-name announcement. When there is no announcement, keep the title and lock in
  place until the header is fully hidden. Rename the button from **Hold preset** to
  **Lock preset**. Open **Preset list** from the dock or with a swipe up. Clear the
  search with the **X** in the field. Restore search, filters, scroll position, and
  remote focus on return.
- Slide Settings and the library in and out over the visualizer. Align the Settings
  insets and put live FPS on its own line in Engine information.
- Keep the full-size portrait playback controls. In landscape, put compact playback
  controls at the lower left and six labeled preset actions in two bottom-right arcs.
  Fill the inner quarter-circle with the active theme’s accent color. Extend the outer circle
  to the bottom edge while keeping
  its buttons clear of the navigation
  area, FPS, and Cast. Use two rows when space or large text makes the arcs unsuitable.
- Keep the visible Cast label and open a compact, themed device picker from the
  visualizer. Place the themed FPS badge just to its left and animate the row with
  the preset title and Cast visibility.
- Name the built-in palettes Mint, Sky, Amber, and Lilac. Add dark and light BeatDrop,
  Yandere (Una), Sirius, and The Pink Thing palettes. The Pink Thing uses the BeatDrop
  transition editor colors. Refine Sirius with golden-yellow panels and scarf-blue
  accents, and soften Yandere (Una) with muted plum and lavender.
- Show a single picker entry for each adaptive palette. Choose System, Light, or Dark
  below the palette picker. Reset preserves the selected appearance mode.
- Add light variants for Mint, Sky, Amber, and Lilac. Add Material You above
  **Custom colors**, with system-generated colors on Android 12 and newer and
  a fixed light and dark palette on Android 5–11.
- Add an optional profanity filter below **Preset name during transitions**.
  Mask matching text in the preset header, Preset list, and ambient preset picker.
  Preset files, search, favourites, and playback continue to use original names.
- Apply palette-aware text colors to Settings dropdowns,
  including the frame-rate menu. Put **Custom colors** last with accent and panel
  color pickers, hex input, and up to 80% panel transparency. Keep the dialog opaque
  and show the selected transparency in a separate sample. Provide contrast backing
  for controls and an opaque High contrast mode.

### Playback, wallpaper, and compatibility

- Apply HDR to the renderer surface and keep the activity controls in SDR.
- Fill the preset video texture with the decoded LibVLC frame so presets control its projection.
- List Google Cast receivers first and collapse duplicate Google Cast routes with the same
  receiver ID. Apply the active theme and font to receiver rows as they are discovered.
  Keep the system wireless display shortcut in Settings. On Android 11 and newer, scan for Wi-Fi Direct display receivers
  when Cast opens and list devices that advertise receiver support. Detected peers without a
  selectable route open Android Settings for pairing. Prefer the selected system display
  on return. Google Cast and MilkDrop Live remain available for compatible receivers.

- Show **Cast** only when a supported receiver is discovered or a cast is in
  progress. Change the label to **Connecting…** and then **Stop cast**. Restore
  **Cast** after disconnecting if a receiver is still available.
- Use one-finger preset shortcuts during casting when swipe gestures are enabled.
- Refresh the graphics support and Live Receiver screens with themed cards and
  remote-accessible actions.
- Put HDR10 output and live calibration after Screen-Dependent Render Mode. Changing
  HDR mode keeps the current preset and renderer state.
- Preserve above-white values in the final preset shader composite with an FP16
  target on compatible HDR devices. Keep feedback, blur, and classic effects in
  their normalized formats, and keep cast output in SDR.
- Add **Highlight compression** to **HDR Calibration**. Hide the test pattern
  to preview the hue-preserving highlight roll-off on the current preset.
- Fix the preset-switch feedback handoff in HDR and SDR. Clear the incoming
  feedback buffers and copy the outgoing preset's feedback after the first
  frame establishes the new viewport and buffer format.
- Add a video texture decoder picker after Quality with Automatic, ExoPlayer,
  LibVLC, and Android MediaPlayer. On failure, try the other video decoders and
  one random replacement video. Try up to two replacement GIFs for a failed GIF.
- Load GIF, WebP, and video as preset textures. Loop video silently and start
  seekable videos longer than two minutes at a random position.

- Slide the selection highlight between audio sources. Animate Reset for Audio
  sensitivity, FFT Shader Scaling, and Noise Floor, with defaults of 1.0×, 0.45,
  and 0.10 respectively.

- Temporarily remove system-wide track titles, artist names, and album artwork.
  Remove the notification listener from all builds and keep the playback buttons.
- Package ARM64, 32-bit ARM, x86, and x86-64 in one standard v3 sideload APK with
  LibVLC, ExoPlayer, and Android MediaPlayer. Keep Android 5.0 as the minimum.
  Single-architecture and compact builds are available through optional build flags.
- Add Live Wallpaper and an interactive Daydream screensaver, including a shared
  single-preset picker and shared audio, graphics, and frame-rate limits. Hide the
  FPS counter on both ambient surfaces and its toggle and readout in their Settings.
  System Settings entry points open at the top on a black background.
- Stop playback projection on exit and when the last visible wallpaper or screensaver
  closes. Resume wallpaper rendering when Android restores its visible surface.
- Keep a stable color for each drawing finger. Apply uncapped pinch and twist to
  the preset’s zoom and rotation and restore its normal motion when a finger lifts.
- Keep legacy mono Internal capture available on Android 5+ without a screen-sharing
  prompt. Use the actual music output rate when the legacy effect reports a stale
  rate, and keep earlier samples out of short snapshots. Retain the main visualizer’s
  microphone fallback. Normalize mono capture so the visualizer stays responsive at low
  playback volume, and clear the waveform when playback pauses, stops or capture stalls.
- Pause the stereo playback reader during app switches and reuse the approved capture
  session on return while Android still allows it. Release the session on exit.
- Carry an active playback grant through short wallpaper and Daydream handoffs.
  Retry stopped readers while an ambient surface remains visible. Clear the
  stereo setting when Android ends the capture session.
- Fix MilkDrop 1.05 beta `sound()` calls in preset equations and custom-wave code.
  Evaluate them against the full unaligned audio window and preserve bare `sound` variables.
- Keep shader helper calls in every element of brace initializers so the ORB
  Planetary Alignment presets and MilkDrop2077.R148 can compile their warp shaders.
  Preserve component-wise scalar addition and subtraction on HLSL matrices,
  including the ORB warp rotation adjustment.
- Update projectM and adapt MilkDrop’s preset parser and shader compatibility patches.

### Fixed

- Keep the selected touch mode active while casting, including multi-finger
  waveform drawing, pinch and twist, and shader pointer input. Preserve
  multi-finger gestures across the cast status card and keep preset swipe
  shortcuts available outside drawing mode.
- Keep Android TV controls, Settings, and Preset list inside overscan-safe margins.
  Open Settings with its toolbar visible and its Close button focused.
- Prevent MilkDrop Live receiver video from being hidden by the local renderer.
  Improve AVC startup and recovery, and retry once at up to 720p and 30 FPS if
  the first stream fails before displaying video.
- Fix the horizon in **martin - ice elamec disco mix** by using the final
  operand of parenthesized HLSL comma expressions in the composite shader.

## [2.2.0] - 2026-11-27

### Changed

- Show the media output route and device-reported supported sample rates, PCM bit
  depths and channel counts below PCM capture, including Bluetooth, USB and wired
  outputs. Refresh on connection changes while Settings is open; mark active
  playback format and bitrate unavailable rather than infer them from capture.


- Add screen resolution, the bundled projectM-eval version, and live PCM capture
  bitrate, sample rate, bit depth and channel count to Engine information.
- Widen landscape Settings, reserve space for its header, and apply side insets
  only where system bars or cutouts overlap the centered sheet.

- Turn off Stereo Internal audio and fall back to mono when screen-capture
  access ends, keeping the saved setting and switch in sync.

- Restore packed 8-bit legacy decay for flame presets without changing custom
  warp shader inputs or transition blending.

- Recognize sampler identifiers without mistaking shader helper function names for
  textures, restoring Milksplat shaders that failed to compile or rendered black.

- Support HLSL remainder assignment (`%=`), restoring composite shaders that
  previously failed to load, including Sam Gillman's Strobing Lights.

- Prevent zero-strength shader effects from turning the composite frame black through
  `0 / 0`, including Rainbow Spider's flash calculation.

- Shrink unused release code and resources while retaining all four CPU architectures,
  the native rendering bridge and Google Cast integration.

- Lower the minimum Android version to Android 5.0 (API 21), with legacy audio,
  service lookup, pointer and casting fallbacks. Local visualization still requires
  OpenGL ES 3.0; stereo Internal capture remains Android 10+.

- Show the GPU, OpenGL ES driver version and live audio capture sample rate in
  Engine information; stop displaying the rate when capture becomes inactive.
- Restore the previous sidebar visibility when Settings is dismissed, including
  outside taps in landscape, Close and Back.
- Explain swipe controls in Settings and show the MilkDrop app version above engine FPS.
- Refine Settings engine information, including compatibility patches, shape drawing
  optimizations, measured FPS and the bundled upstream source.

### Fixed

- Restore the previous-frame blur source used by BeatDrop, fixing missing fractal
  feedback in Flexi's Fractal Remix Weed and Fractal Remix Rand Tex presets.
- Support integer output exponents in scalar and vector shader `frexp()` calls,
  fixing the dark fallback in Silicon Life (Devolution Mix).
- Prevent taps on the preset-list background from toggling the sidebar.
- Stream shape fills and source-over borders through shared geometry uploads while
  preserving each instance's fill/border order and all thick-outline passes; retain
  the existing batching path for shapes that start in additive mode.
- Reuse unchanged shape uniforms and exact polygon trigonometry; retain every
  instance's equation execution, memory writes, packed colors and texture behavior.

- Replace per-instance vertex resizing with C++14-compatible batching of consecutive
  compatible shape fills, including textured fills, and additive borders. Preserve
  source-over border order, sampler/color compatibility and equation/memory side
  effects; bound temporary batch storage.
- Remove the orientation selector and follow system rotation in all four directions.
- Allow Auto quality upgrades near 59 FPS so 60 Hz displays can recover resolution.

- Hold Auto quality at 30–60 FPS, lowering resolution after sustained readings below
  30 FPS and allowing upgrades above 60 FPS while respecting the selected FPS limit.

- Build blur feedback from the current post-warp image, following BeatDrop's pass
  order and correcting excessive feedback in presets such as Digitally Frosted.
- Preserve feedback textures when manual or Auto quality changes render resolution.
- Skip uploads and drawing for zero-radius shapes without visible borders while
  retaining every instance's equations and memory writes.

- Keep Favourite and Hide icon states independent of the playing-row highlight,
  use current ratings after permission changes, and retain the open list/focus
  when toggling presets. Add explicit remote row/header traversal and preserve
  the focused button column when moving between preset rows.

- Restore the playing preset's row highlight and update it live without moving
  the list's scroll position or focus. Keep the preset list open after selection.

- Restore mouse-hover and touch-press highlights on sidebar and media buttons,
  keeping idle backgrounds transparent and remote focus visibly bordered.

- Include the circular waveform's closing vertex in smoothing, matching
  MilkDrop's complete loop instead of omitting the last segment.

- Restore full waveform opacity above equal volume thresholds, matching
  BeatDrop saturation instead of retaining a faint base alpha. This restores
  circular waves and their feedback detail in Flexi presets such as Julia Burst,
  Dawn Has Broken and The Way It's Meant to Be Played. Keep exact-threshold and
  zero-alpha cases finite, without changing normal or reversed thresholds.

- Offer Close and Switch to Live Receiver on devices without OpenGL ES 3.
  Receiver-only mode waits for a phone/tablet, returns to waiting after casting
  stops, and exits with OK/Back only while waiting. Video decoding does not
  initialize projectM or require audio/storage permissions.

- Use the supplied TV launcher banner, keep mobile sidebar buttons transparent,
  and show a consistent filled focus border on TV, including Shuffle.
- Request startup permissions sequentially and fall back safely when a TV does
  not provide the app-specific storage permission screen.
- Let remote OK move from mesh/audio sliders to numeric entry or Reset, with
  explicit return navigation and no accidental activation on key release.
- Adapt direct Live Receiver encoder bitrate to congestion and recover detail
  gradually, without accumulating a video backlog or changing resolution/FPS.

- Restore visible waveforms in LuxXx's "It Speaks Thru Me i (twitchy mix)" and
  Pithlit & Illusion's "Speaker in the Night". Match MilkDrop's volume-opacity
  calculation for descending thresholds and alpha values above one, while
  preserving waveform-mode opacity scaling.

## [2.1.0] - 2026-11-04

Includes everything from 2.0.0 below, which was never released on its own.

Most of this release was contributed by [OfficialIncubo](https://github.com/OfficialIncubo)
in [#3](https://github.com/samir-dahal/MilkDrop/pull/3). Thank you!

### Added

- Extend equation and warp/composite shader q variables to q1–q64, with packed
  shader banks _qa–_qp, including custom shape and waveform contexts.

- Extend undocumented HLSL shader functions with missing math, finite checks,
  gradient noise and texture sampling variants. Correct vector derivative/classification
  results, explicit 3D LOD sampling and ties-to-even rounding. See Docs/SHADER_FUNCTIONS.md
  for texture target requirements and noise compatibility limits.

- Engine information at the bottom of Settings, separated from the controls: live measured
  renderer FPS, patched projectM engine details, upstream version and the full commit used
  for the build. Refresh FPS only while Settings is visible and the app is in the foreground.
- FPS choices of 24, 30, 45, 50, 60, 120 and Max (Unlimited), preserving saved frame rates.
- Transition times of 2.5 and 3 seconds, plus Random: sample a duration from 0.5–5 seconds
  per preset transition and use it consistently for the blend and its timer.
- Wireless display / Miracast shortcut in the Cast picker and Settings. Detect connected
  presentation displays, including those paired in the phone's system picker, and restore
  visual-only output on returning to MilkDrop without a TV app. Keep manual Stop respected
  and unregister display listeners on pause. Firmware Miracast support is still required.
- Direct MilkDrop Live receiving in the foreground TV app, discovered on the local network.
  Send H.264 frames with decoder feedback, bounded queues and key-frame recovery instead
  of a buffered video-player timeline. Restore local TV rendering/audio on disconnect.
- Foreground visual casting to Google Cast video receivers and Android-exposed external
  display/Miracast routes. Show a rounded Cast/Stop cast button as receivers appear, keep
  controls on the phone, and return visuals locally when casting stops. Use bounded stream
  buffers, encoder fallback and lifecycle cleanup while retaining Android 9 support.
- Saved Preset name during transitions toggle after Change on big beats, enabled by default.
  Disable the preset-change name popup while keeping the name available in the sidebar.
- Match search words in any order, ignoring case and extra whitespace, and show result
  counts and clear messages for empty search results, empty libraries or no favourites.
- Time per preset choices of 10, 15, 20, 25, 30, 45 and 60 seconds; Additional random time
  options of Off or up to 5, 10, 15, 20, 25 and 30 seconds; and Transition time choices of
  0.5, 1, 1.5, 1.7 (default), 2 and 5 seconds. Preserve existing saved preset durations.

### Changed

- Restore the “Wireless display / Miracast…” shortcut label; Android owns the
  wireless-display toggle wording in its system Settings screen.
- Preserve function-like shader macro grouping, allowing Carnival Ride's
  multi-statement distance-field macros to compile.
- Prefer 1080p encoding for standard Google Cast fallback and direct MilkDrop Live,
  retaining lower-resolution encoder fallbacks.
- Use a quality dropdown with Auto and eleven resolution tiers from 10% to 100%.
  Auto respects the saved frame-rate limit and adjusts resolution around 50–60 FPS,
  scaling the range down for intentional limits below 50 FPS.
- Hold Auto quality through brief FPS dips, require two low-FPS samples to step
  down below 50 FPS, and allow one step up per second when the measured rate reaches 60 FPS.
- Add remote Up/Down navigation between the sidebar and Cast, and Left/Right
  adjustment of focused mesh number fields.
- Extend audio sensitivity to 25×, with a reset to 1× beside the slider.
- Add a saved Swipe gestures toggle, enabled by default.
- Pulse mouseclick on touch/mouse press instead of release; keep mousedown active
  throughout a hold and preserve short taps between rendered frames.
- Allow visualization swipes with the control bar shown or hidden, preserving overlay interactions.
- Use the sidebar's translucent background for Settings and the preset list.
- Restore the sidebar after closing or selecting from the preset list when opened with its
  List button. Swipe up and remote Up return to hidden controls.
- Silence taps and swipe shortcuts on the visualization, while preserving normal UI sounds.
- Make preset-list header focus move between Search, Favourites and Close with a remote;
  retain search cursor movement while the on-screen keyboard is open.
- Swipe right for the previous preset and left for the next while the UI is hidden.
- Order audio source choices as Auto, Microphone, then Internal.
- Keep Shuffle white when on and dimmed white when off, with a transparent background
  and a white outline for remote focus.

### Fixed

- Parse parenthesized HLSL constructors through the expression path, preserving
  swizzles and indexing. Restore Altar to a Shadow Eminence's composite shader.
- Use BeatDrop-style smoothed frame timing for beat-variable attack/release and
  reference averages, reducing envelope changes caused by uneven frames and pauses.
  Preserve the existing frequency bands and FFT mapping.
- Preserve empty shader defines without consuming the next line, restoring
  Heartfelt's post-processing flags, color treatment, and animation fades.
- Preserve HLSL signed floating-point remainder for `%` and `fmod()`, correcting
  negative-input masks such as the striped background in Random Trippy Party.
- Apply fixed and Auto quality resolution scaling while casting, using the
  negotiated cast size; remove the separate 720p Wireless Display render cap.
- Accept spaced HLSL directives, comma-separated loop clauses, and correctly
  bound casts; support boolean saturate and packed float4 array initializers.
- Initialize shader global arrays as arrays rather than out-of-bounds elements.
- Preserve the base video-echo passes at zero gamma, restoring legacy presets
  that rendered black or solid white.
- Discover `.jfif` JPEG textures, including AVS Swirling's Pattern_047 image.
- Match BeatDrop's preset beat-variable analysis: zero-padded stereo spectrum,
  inclusive frequency bands, and raw-band temporal averages. This corrects the
  audio-driven physics and color ratios in Flexi's recursive shape presets.
- Pack custom-shape colors, opacity and outlines to 8-bit values before
  interpolation, matching BeatDrop's truncation and byte wrapping in recursive effects.
- Preserve shader-specific warp sampler bindings instead of overriding them with
  the fixed-function `bTexWrap` sampler, restoring polar feedback in
  `Flexi - trickster interstate`.
- Accept both inline and hoisted upstream sampler declaration regexes in the
  compatibility patch.
- Restore smoothed `*_att` band values so beat-ratio tests can emit custom dots,
  and match preceding-pass texture addressing for recursive feedback shapes.
- Translate the HLSL identifier `active` safely for GLSL, fixing the warp shader
  compile failure in `CaYaDev - Data Corridor`.
- Preserve named shape image transparency, including the idle M and headphones,
  while retaining BeatDrop-compatible diffuse alpha for feedback shapes.
- Use shape opacity independently of feedback texture alpha in legacy textured
  drawing, matching BeatDrop's diffuse-alpha blend state. This restores presets
  such as `shifter - swarm` that otherwise fade to black.
- Support shader all/any reductions for Domains and mipmapped disk textures for
  Heartfelt’s focus blur. Retain sampler wrap/filter modes and owned GPU lifetimes.
- Match BeatDrop’s actual previous-feedback blur input, correcting the earlier
  post-warp interpretation, and pass raw feedback between presets so Normalyzer
  does not inherit the previous composite’s bright background.

- Preserve HLSL float1 vector semantics when resolving pow overloads. This restores
  Digital Sea’s shared bright highlights instead of generating separate RGB bands,
  while retaining component-wise pow for ordinary scalar exponents.

- Add scalar/vector HLSL frexp support for Silicon Life, define zero-length
  normalization for feedback presets such as Normalyzer, and generate blur textures
  from the current post-warp frame to align composite lighting with BeatDrop.

- Combine Smooth/Instant into Transition time, with 0 s (Instant) after Random; add
  a 5-second preset duration and preserve saved timing choices.
- Turn off Stereo Internal audio and resume mono when screen-sharing consent is
  cancelled or dismissed. Clarify the FPS and bundled engine information in Settings.

- Preserve shader texture lookups following comments that mention a sampler, fixing
  the blank Rotated Radial Blur preset.
- Align custom waves to D3D9 pixel centers so edge-drawn feedback presets, including
  PieturP's stripes presets, render correctly on GLES.
- Support random texture slots 00–99, including the texture distortion and smoke
  used by the Chaotic and Epic Laser Beams remix.
- Show Cast/Stop cast only alongside the sidebar controls, retaining the Settings/preset-list
  visibility rules. Replace the connecting spinner with an animated cast signal icon and
  stop its animation whenever the button is hidden or the app is paused.
- Resolve Google Cast names from the active session and try the connected Wi-Fi Direct
  peer when a wireless display exposes only a generic label. Optional Nearby devices /
  Location access is requested only for that fallback, with bounded queries and cleanup.
- Remove the fixed 30 FPS casting cap. Follow the selected frame rate within negotiated
  encoder limits, support up to 60 FPS for Google Cast video, and keep older encoder fallbacks.
- Shorten HLS segments to a one-second target and startup/live windows to about three seconds.
  Request fresh key frames and recover from encoder/preset stalls without oversized segments.
  The default Google receiver's startup screen and playback buffer remain receiver-controlled.
- Exclude the phone's localized local route label (including Telefon) when resolving a
  wireless receiver name. Use the connected TV/projector name when Android exposes it.
- Limit the advertised Google Cast live playlist to about three seconds while retaining
  older segments for pending requests. Seek back to live playback when reported lag
  exceeds eight seconds, with a cooldown to prevent repeated seeks on slow receivers.
- Prefer connected route names over generic Cast Receiver display labels and autosize long
  receiver names. Explain Google Cast's buffered delay in the casting status.
- Request wireless-display disconnection through Android routing APIs on Stop cast. Verify
  that the display disappeared and open system settings if firmware requires manual disconnect,
  retaining the connection status until it actually ends.
- Use an RGB casting texture compatible with alpha-less render surfaces, fixing invalid
  framebuffer copies that could leave the receiver gray. Synchronize shared casting
  textures in both directions, match shader varying precision,
  preserve AVC parameter sets reported separately, and avoid skipping frames at 30 fps.
- Hide Cast/Stop cast while Settings or the preset list is open; animate the cast icon while connecting.
- Accept bare `randXX` texture calls alongside `sampler_randXX` names. Bind short
  random-texture aliases to the selected texture unit, retain each shader's sampler
  name and filter/wrap settings when reusing a random slot, and deduplicate shared
  uniform declarations. Respect filename prefixes such as `rand00_Stu` with sampler qualifiers.
- Handle comma-separated texture sampler declarations, the HLSL variable name `smooth`,
  and whole matrix-row assignments when translating preset shaders to OpenGL ES.
  Fix shader compilation failures in martin - klingonian server bank and
  martin - nivush - emergency power supply only, including binding the latter's skin texture.
- Recognize shader `#ifdef` and `#ifndef` directives, including nested branches and comments.
  Fix preprocessing failures in presets such as IkeC - Equalizer that use optional visual modes.
- Restart the switching countdown when duration or random time changes. Auto-advance off
  resets and holds the countdown at zero; enabling it starts again. Preserve preset animation
  and blends in progress, and discard stale search results after editing or closing the list.

## [2.0.0] - 2026-10-17

### Fixed

- Check graphics support before creating the renderer. OpenGL ES 2-only projectors show a
  compatibility message instead of attempting to create an unsupported ES 3 surface.
- Preset shader feature checks such as `#if HAS_FFT_PEAK` and
  `#if defined(HAS_FFT_PEAK)` now evaluate correctly, including nested inactive branches.

### Added

- Touchscreen shortcuts on the visualization while the UI is hidden: swipe left/right for previous/next preset,
  up for the preset list, and down to toggle shuffle. Preserve tap controls, overlay touch
  handling and shader pointer input; ignore short drags and multi-touch gestures.
- Remote shortcuts with the UI hidden: OK shows controls, Left/Right change preset,
  Down toggles shuffle, and Up opens the preset list. Hold OK on the control bar to hide it;
  normal D-pad and OK navigation remains available while the UI is visible.
- Android TV launcher entry and banner, visible remote focus, D-pad access to preset rows
  and settings, and focus restoration when closing panels. Back hides controls before exit.
- Auto audio source: prefer Internal playback, use the microphone during silence or when
  Internal capture is unavailable, and switch back when sound resumes. Includes a live
  source description, capture retries, and pause/resume handling when leaving the app.
- Shader functions `get_fft_peak()`, `get_fft_peak_hz()`, `get_wave()`, `get_wave_left()` and
  `get_wave_right()`, alongside a BeatDrop-style clean FFT for `get_fft()` and `get_fft_hz()`.
- Local system date/time and pointer inputs for shaders and preset equations. Touch input
  remains available while interacting with controls, settings and the preset list.
- Live, saved sliders for audio sensitivity (0–10×), FFT Shader Scaling (0–2, default 0.45),
  and FFT Shader Noise Floor (0–1, default 0.10).

### Changed

- Default to Low render quality on devices reporting low RAM, preserving saved choices.
- Shader Hz lookups follow the capture sample rate; overlapping Internal audio snapshots
  are analyzed without concatenating them into a false continuous waveform.
- Launcher icon now uses the supplied MilkDrop spiral artwork.
- Denied recording permission and unavailable microphone input display an explanation
  instead of failing during audio startup.

## [1.1.0] - 2026-10-03

### Added

- New controls: Prev, Next, Shuffle, Favourite, List and Settings as icons with labels, plus
  media keys (previous track, play/pause, next track) for whatever audio app is playing.
- Settings sheet with every option visible at once: Auto-advance, Change on big beats, Time per
  preset (10/15/30/60 s), Transition, Frame rate, Quality and Audio source.
- Landscape: the app follows the phone's rotation; the controls become a single row.
- Preset name at the top while the controls are up, and for a couple of seconds on each change.
- Favourite and hidden presets. Favourite from the control bar or the List; the List can show
  favourites only. Hidden presets are skipped by Next, Shuffle and Auto-advance and stay in the
  List, dimmed. Both are kept in `MilkDropApp/favourites.txt` and `MilkDropApp/hidden.txt`.
- Internal audio source: phone audio without Android's screen-capture consent dialog, at
  lower detail. Audio source is now Mic or Internal.
- MilkDrop 3 presets:
  - 16 custom shapes and waves per preset (was 4).
  - `get_fft()` / `get_fft_hz()` in preset shaders, used by MilkDrop 3's equalizers.
  - Texture samplers declared by the texture's plain name.

### Changed

- The screen stays on while the visualizer is showing.
- Audio reaches the visuals in ~10 ms steps instead of ~80 ms, so they react sooner.
- The microphone uses the unprocessed input (no voice auto-gain or noise suppression) on phones
  that support it.
- Minimum Android version lowered to Android 9 (API 28); 32-bit ARM devices are supported.
- Presets get the real frame rate. It was always reported as 35, so presets that scale motion
  by it ran too fast at higher frame rates.

### Fixed

- Many MilkDrop 3 presets whose shaders failed to load now work: failures among the 390 MilkDrop
  3 presets went from 60 to 9. The fixes are in the shader translation (`tanh`/`sinh`/`cosh`,
  macro handling, declaration scoping, `sincos`, integer multiply, variables named like GLSL
  built-ins) and apply to all presets.
- Shader failures are logged with their cause (logcat tag `MilkDropShader`).

## [1.0.0]

First build: projectM 4.1.7 visualizer with internal-audio and microphone capture, preset list
with search, and tuned frame pacing for the Galaxy F15.

[Unreleased]: https://github.com/samir-dahal/MilkDrop/compare/v3.0.1...HEAD
[3.0.1]: https://github.com/samir-dahal/MilkDrop/compare/v3.0.0...v3.0.1
[3.0.0]: https://github.com/samir-dahal/MilkDrop/compare/v2.2.0...v3.0.0
[2.2.0]: https://github.com/samir-dahal/MilkDrop/compare/v2.1.0...v2.2.0
[2.1.0]: https://github.com/samir-dahal/MilkDrop/compare/v1.1.0...v2.1.0
[1.1.0]: https://github.com/samir-dahal/MilkDrop/compare/5c195a4...v1.1.0
