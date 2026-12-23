> [!WARNING]
> **Android sideloading is getting harder.**
>
> Google plans to start expanding Android developer verification globally in January 2027, with the rules gradually extending to more installation sources on certified devices. Installing an unregistered APK can require extra steps through Android's advanced sideloading flow. See [Google's rollout announcement](https://developer.android.com/blog/posts/android-developer-verification-2027).
>
> MilkDrop is distributed as a sideloaded APK. If you want to keep independent Android apps easy to install, **spread the word** and share the [Keep Android Open campaign](https://keepandroidopen.org/en/).

---

# MilkDrop Visualizer

<p align="center">
  <img src="https://github.com/user-attachments/assets/cc377162-fac9-45eb-9fbb-fb13e9747961" width="250" alt="MilkDrop screenshot" />
</p>

A personal, sideloaded Android app that renders MilkDrop/projectM-style visuals reacting to
whatever audio is playing on the phone (YouTube, browser audio, games), using presets and
textures loaded from external storage. Not intended for Play Store distribution.

## MilkDrop 3.0.0

**Wavluent** is the name of the redesigned interface in MilkDrop v3.

The standard v3.0.0 sideload build is a single universal APK for Android 5.0 and
newer. It includes ARM64, 32-bit ARM, x86, and x86-64, with ExoPlayer, LibVLC, and
Android MediaPlayer. The signed, optimized release APK is **81.36 MiB** and covers renderer-only
HDR, LibVLC texture framing, and native wireless display routing. See the
[v3 sideload build and device checks](Docs/RELEASE_BUILD.md#v3-sideload-build).

Real-time track titles, artist names, and album artwork are temporarily removed.
The APK omits the notification listener, and the previous, play/pause, and next
buttons remain available. See the [3.0.0 changelog](CHANGELOG.md#300---2026-12-23).

The first-run welcome card explains the gestures and links to BeatDrop Resources, MilkDrop
MegaPack, and NestDrop's Cream of the Crop. It shows where to put presets, textures, and optional
BeatDrop `.bdtrans` transitions. The **Tap to show controls** hint appears after permissions.
Continue to the Wavluent introduction for the portrait dock, landscape controls, and
appearance options. In the **Appearance** section of the main Settings screen, use
**Choose font** below **Colors and contrast** to import a `.ttf` or `.otf` file. MilkDrop applies the font immediately and
remembers it after relaunch. **Reset to system font** restores the original text style.
The Wavluent introduction explains these controls. **Settings → Controls help** provides a separate reference for
gestures, preset navigation, and playback buttons. The preset title centers while the controls
are hidden and aligns to the start edge when they reappear. The title alignment and lock
animate only during a preset-name announcement. Otherwise, when you hide the controls,
the title and **Lock preset** button stay in place until the header finishes sliding out.
The landscape dock places preset controls
in two arcs at the lower right, with a solid inner quarter-circle in the active theme’s accent color.

The preset equation parser recognizes MilkDrop 1.05 beta `sound()` calls in per-frame
and custom-wave code. They read the full, unaligned audio window.
See the [beta preset audio notes](Docs/SHADER_INPUTS.md#milkdrop-105-beta-preset-audio).

The shader translator keeps function calls in brace initializers and applies scalar
addition and subtraction to every matrix element. These fixes address warp shader
fallbacks in the ORB Planetary Alignment presets and MilkDrop2077.R148.
See the [shader translation notes](Docs/SHADER_FUNCTIONS.md#hlsl-translation-behavior).

## Building

Requires Android SDK with NDK `27.0.12077973` and CMake `3.22.1` installed. Use JDK 17,
as used by CI.
`local.properties` must point `sdk.dir` at your SDK.

```bash
git submodule update --init --recursive
./gradlew installDebug
```

The native build compiles `libprojectM` and `libprojectM_playlist` from source (vendored as a
git submodule at `native/projectm`, tracking upstream `master`) rather than using a
prebuilt binary, so presets/API stay in sync with that exact version.

Normal submodule initialization uses the commit recorded in this repository. To update to the
latest upstream `master` locally, run:

```bash
git submodule update --init --remote native/projectm
git -C native/projectm submodule update --init --recursive
```

For the optimized, installable release APK, see [release build instructions](Docs/RELEASE_BUILD.md).

Ready-built APKs are on the [Releases page](https://github.com/samir-dahal/MilkDrop/releases), each with its changelog and setup
instructions. GitHub Actions builds and publishes one whenever a version tag such as `v2.2.0` is
pushed (see [Publishing a release](Docs/RELEASE_BUILD.md#publishing-a-release)), fetching the
latest projectM `master` and logging the commit used. Releases use the project's debug signing
configuration; each fresh runner creates its own key, so installing over a local build or an
earlier release may require uninstalling the existing app first.

## Audio reaction

The native projectM build follows BeatDrop's band analysis: bass **0–200 Hz**, mid
**200–4,000 Hz**, and treble **4,000–20,000 Hz**. Band sums are compared with a
long-term average to produce relative loudness around the preset convention of `1.0`.
The attenuated values use attack/release smoothing. Timing follows elapsed seconds
rather than depending on the selected rendering frame rate.

This is applied to build-directory copies of projectM's `Loudness` implementation; the
submodule and waveform/spectrum data used by presets are unchanged.
Frequency boundaries and response times are CMake cache options in
`app/src/main/cpp/projectm/BeatAnalysis.cmake`; sensitivity is learned automatically rather
than requiring a fixed input-volume threshold. The default bass crossover is 200 Hz. pass
`-DMILKDROP_BASS_HIGH_HZ=250` as a native CMake argument to use a 250 Hz crossover.

The beat-analysis frequency reference is 44,100 Hz, matching Mic audio capture. Internal
uses that reference for beat detection too; its physical band boundaries may differ if
Android's Visualizer uses another sample rate. The separate shader FFT described below
uses the actual capture sample rate. Treble is limited to the analysis Nyquist frequency. The existing short FFT
window also limits separation of very low bass frequencies; these bands are approximate,
not sharp audio filters. This analysis cannot recover audio blocked or omitted by capture.

Preset shaders can use `get_fft()` / `get_fft_hz()`, `get_fft_peak()` / `get_fft_peak_hz()`,
and `get_wave()` / `get_wave_left()` / `get_wave_right()`. Shader FFT follows BeatDrop's
clean FFT, RMS adaptation, smoothing and peak hold. Local date/time and touch/mouse inputs
are also available to shaders and preset equations, including while using the overlay UI.
Shader feature checks support `#if`, `#ifdef` and `#ifndef`, including nested branches,
so optional BeatDrop features can select their supported or fallback code paths.
Shader translation also supports comma-separated texture sampler declarations and
whole matrix-row assignments, and renames HLSL identifiers that conflict with GLSL's
`smooth` keyword. Presets using external textures still need those files in
`MilkDropApp/textures`, including `Martin_Skin_Emergency_Power_Supply.jpg` for
martin - nivush - emergency power supply only.
Random textures accept both `tex2D(sampler_rand00, uv)` and `tex2D(rand00, uv)`.
A name such as `rand00_Stu` selects a texture whose filename starts with `Stu`
(ignoring case); place the supplied `Stu*.jpg` images in `MilkDropApp/textures`.
Random slots keep the same selected image across the preset's warp and composite shaders.
See [shader inputs and audio controls](Docs/SHADER_INPUTS.md) for names, coordinate
conventions, examples and capture limitations. The BeatDrop notice is included in the APK
at `assets/licenses/BeatDrop.txt`.

The shader parser now uses the final operand of a parenthesized comma expression.
This fixes the horizon expression in **martin - ice elamec disco mix**, which
previously generated invalid GLSL for the composite shader.

## Setting up presets

Installing the APK alone does not create the shared folders. On startup, after storage
access is granted, the app creates any missing folders on external
storage and reuses existing folders and their contents:

- `/storage/emulated/0/MilkDropApp/presets/` — drop preset pack folders here (e.g. "Cream of
  the Crop", "Milkdrop2", "Classic projectM"). Subfolders are scanned recursively.
- `/storage/emulated/0/MilkDropApp/textures/` — drop the Milkdrop base texture pack here, since
  many presets reference shared textures by name.
- `/storage/emulated/0/MilkDropApp/transitions/` — copy BeatDrop `.bdtrans` files here to add
  them to the random selection alongside the built-in effects. See [Custom preset transitions](Docs/CUSTOM_TRANSITIONS.md).

Grant the "All files access" permission when prompted so the app can read these folders.

Existing presets load automatically, including presets inside pack subfolders. On the first
scan, the first discovered preset can start while the rest of the library is scanned. Missing
`presets/`, `textures/`, and `transitions/` folders are created independently. Presets load with
empty texture and transition folders. Existing textures are available to presets that reference them.
If there are no `.milk` presets, the app asks you to add them to `MilkDropApp/presets/`, even if
textures are already present.

Favourite and hidden presets are kept next to them, in `MilkDropApp/favourites.txt` and
`MilkDropApp/hidden.txt`: one preset per line, relative to `MilkDropApp/presets`. They survive
reinstalling the app, can be copied to another phone with the presets, and can be edited by hand
(lines starting with `#` are ignored).

### Animated preset textures

Place GIF, WebP, or video files in `MilkDropApp/textures/` and reference the filename
without its extension, for example `sampler_clouds` for `clouds.mp4`. Presets can use
the same files for textured shapes and random texture slots. Video textures play
silently and loop. When a seekable video exceeds two minutes, MilkDrop chooses a
random starting point.

Choose **Video texture decoder** after **Quality** to prioritize ExoPlayer,
LibVLC, or Android MediaPlayer. **Automatic** tries them in that order in the
universal APK. If the video still fails, MilkDrop tries one random video from
the same texture folder.
A failed GIF can try up to two other GIFs. See [preset textures](Docs/PRESET_TEXTURES.md)
for supported extensions and playback limits.

## Controls

Tap the visuals to show the controls; tap again to hide them. They stay up until you tap again.
Swipe on the visuals to use shortcuts: right selects the previous preset,
left selects the next, up opens the preset list, and down toggles shuffle with brief status feedback. Swipes
work with the control bar shown or hidden, and are disabled over Settings and the preset list. Sliders and the preset list keep their
normal touch behavior. Short drags, diagonal drags and multi-touch gestures do not trigger
shortcuts; touch input still reaches the preset shader pointer variables.
Taps and swipes on the visualization are silent. Buttons, Settings and the preset list keep
their normal interaction sounds, subject to the device's sound settings.
After opening the library with a swipe up or remote Up, closing it or selecting a preset
returns to the visualizer with the controls hidden. Opening it with **Preset list** returns you to the controls. Settings
and the library slide in and out from the bottom and let the visualizer show through.

The preset title is a display-only label at the top. The lock button appears beside it while
the controls are open. With **Preset name during transitions** enabled, preset changes briefly
show the title even when the controls are hidden.

- **Prev / Next** — step through presets. Prev goes back through the presets you actually saw,
  even with shuffle on.
- **Shuffle** — random order instead of folder order.
- **Favourite** — mark the preset that's showing as a favourite.
- **Preset list** — browse or search presets, then tap one to jump to it. Tap the **X** in the search field to clear the query. Each row has a favourite and a
  hide button, and **Favourites** shows only favourites. Hidden presets stay in the list, dimmed,
  but Next, Shuffle and Auto-advance skip them. Back closes the list.
  Search ignores case and extra whitespace and matches all words in any order, including
  folder names. For example, `remix zylot` finds `Zylot - To Deep 13 (Wanders Remix)`.
  The list shows a result count or an explanation when no presets match the query or filter.
- **Settings** — see below.
- **⏮ ⏯ ⏭** — previous track, play/pause and next track in whatever audio app is playing.

In portrait, playback and preset actions share the bottom dock. In landscape, compact playback
buttons sit at the lower left. The six labeled
preset actions follow two arcs in a bottom-right circle. The circle extends to the bottom
edge and keeps its buttons clear of the navigation area. Short windows and large text use two
rows when the arc layout would interfere with other controls.

### Casting visuals

When a supported receiver is discovered, **Cast** appears at the upper right of the
visualizer controls. Choose a TV or projector from the device picker. The button shows
**Connecting…** with an animated icon, then **Stop cast** once connected. After the
session ends it returns to **Cast** if a receiver is still available. The button hides
with the controls and while Settings or **Preset list** is open.

The phone shows the receiver name. The selected touch mode stays active while
casting. With **Draw waveforms** selected, draw with multiple fingers on the phone and
see the waveforms on the receiver, even when your fingers cross the cast status
card. Pinch and twist work in **Zoom & Rotate**, and shader pointer input remains
available. Outside drawing mode, single-finger swipes use the preset shortcuts
when **Swipe gestures** is enabled.

When **Show FPS** is enabled, the counter uses the theme accent and sits to the left of Cast.
It returns to the right edge when Cast hides. The row shifts as the preset title appears or
disappears.

- **MilkDrop Live (recommended for live visuals):** install this version of MilkDrop on an
  Android TV/projector and keep the TV app open. Connect both devices to the same local
  network, then choose the TV with the **MilkDrop Live** subtitle on the phone. No Google Play services are
  required for this path. Direct H.264 decoding, decoder feedback and a bounded frame queue
  avoid the video player's multi-second playback buffer. Slow connections drop stale frames
  and recover at a fresh key frame; actual latency still depends on Wi-Fi and the TV decoder.
  If playback fails before the first frame, MilkDrop retries once at up to 720p
  and 30 FPS. The Android TV app draws incoming video above the local renderer
  to avoid the black screen seen on some TV builds.
  The TV pauses its local renderer and audio capture while receiving; press **Back** on the
  TV remote or **Stop cast** on the phone to return to local visuals. Receiving is advertised
  only while the TV app is in the foreground. Android 5.0 and newer remain supported.
- **Google Cast / Chromecast / Google TV:** requires Google Play services and a receiver on
  the same reachable Wi-Fi or Ethernet network. A configured **MilkDrop Live web receiver**
  receives per-frame fragmented MP4 over a continuous connection and catches up after stalls,
  avoiding HLS's multi-second playlist startup. It opens from the device chooser without a
  TV app installation. Host/register the receiver and supply its Cast app ID as described in
  [custom Cast receiver setup](Docs/CAST_RECEIVER.md). Builds without that ID keep Google's
  Default Media Receiver: the phone serves a session-only H.264 live
  stream with a one-second segment target and roughly three seconds of startup video;
  receiver buffering still adds delay. The app advertises a short
  live window and requests live playback if the receiver reports excessive drift; this
  does not eliminate the receiver's own buffer. Guest networks that isolate
  devices can prevent playback. The Default Media Receiver controls its startup logo;
  the custom receiver replaces the app's player UI but cannot suppress Google's earlier
  application-launch screen. Neither path guarantees zero latency.
- **Miracast / Wireless Display and external displays:** Cast lists Google Cast receivers
  first, followed by system displays, wireless display peers, and MilkDrop Live. All rows
  follow the active appearance and font, including devices found after the picker opens.
  Open **Settings → Wireless display / Miracast…** to reach
  Android's picker even before the Cast button appears. The shortcut can open connection
  settings if Android lacks a dedicated picker. Cast lists Android video routes and
  connected presentation displays. On Android 11 and newer, opening Cast also scans
  for Wi-Fi Direct peers that advertise wireless display receiver support. Allow Nearby
  devices on Android 13 and newer, or Location access on Android 11–12, for this scan.
  Selecting a detected receiver marked **Pair in Settings** opens Android's picker.
  Samsung Smart View and other system pickers may still show displays whose receiver
  details Android does not share with apps. Connect there and return to MilkDrop to
  use a supported connected display for visuals. This requires no
  MilkDrop installation on the TV. The phone's firmware and TV must support Miracast;
  the app cannot add that protocol to a phone that lacks it. If the system only offers
  whole-screen mirroring without a presentation display, it mirrors the phone's UI too.
  Stop cast requests disconnection through Android's route APIs and checks whether the display
  actually disappears. If firmware keeps mirroring, MilkDrop opens system connection settings
  so you can finish disconnecting, and keeps reporting the connection until it ends. The system
  **Enable wireless display** menu item belongs to the phone's system picker. It is
  controlled by Android or the device manufacturer.
  Receiver names come from the selected route/display or, when available, the connected
  Wi-Fi Direct peer. If Android hides the name, MilkDrop may ask for optional Nearby devices
  access (Android 13+) or Location access (Android 6–12) to identify that existing connection.
  Declining keeps casting available; unavailable or ambiguous names remain generic.

Casting follows the selected frame rate within the encoder and receiver's supported limits.
There is no fixed 30 FPS casting limit: presentation displays use rendered frames directly,
Google Cast video supports up to 60 FPS, and MilkDrop Live negotiates the phone encoder's rate.
Older encoders can fall back to lower frame rates or resolution. Max remains limited by the
display, encoder and receiver hardware; wireless transport cannot guarantee zero latency.

MilkDrop streams its visual framebuffer; its network video streams carry no audio or app UI.
Android manages audio routing and whole-screen mirroring for system wireless displays.
Existing audio modes keep feeding projectM. Casting runs only while MilkDrop is in the foreground and stops on
app pause, disconnection or failure; the phone then resumes local visuals. Network video
encoding prefers up to 1920×1080 where supported, with lower-resolution and frame-rate
fallbacks. The selected quality scales the rendered image before encoding; it does not
guarantee that the encoded stream uses the same dimensions. Android 5.0 (API 21) is the minimum
supported version. The device picker lists receivers as they are discovered.

Preset names, favourites, and the resume preset follow the filename confirmed by a successful
projectM load. If projectM skips and removes a failed preset from its internal playlist, later
names and list selections still refer to the correct files. Tap a skipped preset in the list
to explicitly retry it.

### Shader aspect variables

`aspect` keeps projectM's physical screen aspect in both render modes. `aspect_sd` is a
new `float4` available in warp and composite shaders: `.xy` contains the effective aspect
multipliers and `.zw` their inverses. With Screen-Dependent Render Mode on, all four
components are `1.0`; with it off, `aspect_sd` equals `aspect`.

For example, use `float2 p = (uv - 0.5) * aspect_sd.xy;` for shader coordinates that
follow the toggle. Existing shaders using `aspect` retain their original correction.
Preset equation variables `aspectx` and `aspecty` also become `1.0` in screen-dependent mode.

### Settings

- **Auto-advance** — switch preset on a timer. Turning it off resets and holds the switching
  countdown at zero; turning it on starts a fresh countdown. Preset animation keeps running.
- **Change on big beats** — also switch on a sudden jump in loudness.
- **Preset name during transitions** — show the brief name popup on preset changes. On by
  default and saved across launches; turning it off keeps the name available with the sidebar open.
- **Filter profanity in preset names** — mask matching text with asterisks in the preset header,
  transition announcements, Preset list, and wallpaper or screensaver preset selection. Off by default.
  Files, search, favourites, and playback keep using the original names.
- **Time per preset** — 5, 10, 15, 20, 25, 30, 45 or 60 seconds. Changing it restarts the countdown.
- **Additional random time** — Off, 5, 10, 15, 20, 25 or 30 seconds. Adds a fresh random amount
  from zero up to the selected limit per preset. For example, 15 s plus up to 5 s means 15–20 s.
  Off is the default. Changing the limit also restarts the countdown.
- **Transition time** — Random, 0 s (Instant), 0.5, 1, 1.5, 1.7 (default), 2, 2.5, 3 or 5 seconds.
  Random picks one of those fixed durations independently for each preset change, including
  automatic changes. The same duration drives the timer and rendered blend. Changes apply
  to the next blend, preserving any blend already in progress. Smooth blends can use built-in
  effects or [custom BeatDrop transitions](Docs/CUSTOM_TRANSITIONS.md).
- **Frame rate** — 24, 30, 45, 50, 60, 120 or Max (Unlimited). Max removes the app's cap;
  rendering still follows display refresh and device performance. Network casting also follows
  negotiated encoder/receiver limits. Existing saved FPS choices are preserved when updating.
- **Per-point mesh size X/Y** — independent sliders and editable numbers from 8 to 300;
  default 32×24. Higher values increase warp detail and processing cost.
- **Quality** — Auto or 10%, 15%, 25%, 35%, 40%, 50%, 65%, 70%, 75%, 85% or 100%.
  Percentages scale each render dimension, not total pixel count. Quality never changes
  mesh size. Auto starts at the highest tier and adjusts from measured FPS while retaining
  the selected frame-rate limit. Two consecutive low-FPS samples lower one tier; exceeding
  the target permits one step up per second. At a 60 Hz target, 30–58 FPS holds steady,
  below 30 FPS lowers quality, and approximately 59–60 FPS permits an upgrade. Lower intentional
  frame-rate limits reduce the thresholds to match.
- **Swipe gestures** — enable or disable the visualization's swipe shortcuts. Pointer
  variables continue working when shortcuts are disabled.
- **Screen-Dependent Render Mode** — fit custom waves, shapes, built-in waves, and per-vertex
  motion to full-screen coordinates, following BeatDrop's screen-dependent convention. Off by
  default for standard projectM rendering. Applies immediately and is saved across launches.
- **Show FPS** — display the measured local frame rate over the visualizer. The counter hides
  while Settings or the preset list is open.
- **Multi-touch mode** — draw audio-reactive waveforms. Each finger keeps the color it receives
  when it touches down. In Zoom &amp; Rotate mode, pinch or spread to change the preset’s zoom
  motion and twist in the direction you want the preset to rotate. Both gestures continue past
  their previous limits, including across full turns. Lift a finger to restore normal preset motion.
- **Audio source**:
  - *Auto* — uses Internal when sound is available, falls back to the microphone after
    about 1.2 seconds of silence, and returns to Internal after about 100 ms of sustained
    sound. Brief pauses do not trigger a switch. The description shows the source in use.
    Internal monitoring continues while the microphone is active, and unavailable capture
    sources are retried. Blocked playback also triggers the microphone fallback.
  - *Microphone* — the microphone; works with any player and picks up the room.
  - *Internal* — Android's legacy mono Visualizer snapshots, available on Android 5+
    without a screen-sharing prompt. The waveform uses normalized levels so it stays visible at low
    playback volume. At zero volume, it can only visualize samples the device still exposes. It receives
    silence when playback stops or capture stalls. Choose Internal with Stereo Internal audio off
    if you want the waveform to stay quiet during pauses. Auto can switch to the microphone.
- **Stereo Internal audio** — optional playback capture for Internal and Auto on Android
  10+. It asks for consent and requests separate left and right channels. MilkDrop pauses
  its reader when you switch apps and resumes it on return if the grant is still valid.
  Exit MilkDrop to release the grant. Microphone stereo is independent. See [capture details](Docs/SHADER_INPUTS.md).
- **Audio sensitivity** — 0–25× input gain for the visuals; default 1.0×, with a Reset
  button beside the slider.
- **FFT Shader Scaling** — 0–2; default 0.45.
- **FFT Shader Noise Floor** — 0–1; default 0.10.
- **Wallpaper &amp; screensaver** — open Android's live wallpaper or screensaver settings to
  choose MilkDrop. To use one preset for both, turn on Single Visual Mode, choose a preset from
  the list, and tap Use. Both modes share the app’s audio source, sensitivity, graphics quality,
  and frame-rate limit. The FPS counter is available in the main visualizer. Wallpaper and
  screensaver views and their Settings omit it. Audio capture depends on the Android version
  and permissions. Opening Settings from either system picker starts at the top on a black background.
  An active playback capture grant can carry over into a visible wallpaper preview or
  screensaver. Audio availability still depends on the system allowing the selected source.
  Touch the screensaver to interact and use Back or Exit screensaver to leave it.
  The wallpaper pauses while Android hides it and resumes when its surface is visible again.
  MilkDrop releases its playback-capture session when the app exits or the last active visualizer closes.

The audio sliders apply immediately and are saved. Audio sensitivity affects the samples
used for visualization, while FFT scaling and noise floor adjust shader FFT output.
The audio source highlight slides between Auto, Mic, and Internal. Each audio slider has
a **Reset** button that animates back to its default. Audio sensitivity returns to 1.0×,
FFT Shader Scaling to 0.45, and Noise Floor to 0.10.
Auto requires microphone permission. It pauses capture while the app is in the background
and resumes automatically when you return. Your selected audio mode is saved across launches.

**Settings → Appearance → Colors and contrast** offers Mint, Sky, Amber, Lilac,
BeatDrop, Yandere (Una), The Pink Thing, Sirius, and Material You. Each built-in palette
appears once and adapts to **System**, **Light**, or **Dark** under **Appearance mode**.
**Reset** keeps the selected mode. **Material You** sits above **Custom colors**.
It uses Android's system-generated colors on Android 12 and newer and a fixed
lavender palette with light and dark variants on Android 5–11.
The Pink Thing uses the BeatDrop transition editor palette, with charcoal and bright
pink in dark mode and blush and deep rose in light mode. Sirius pairs yellow-toned
panels with scarf-blue accents. Yandere (Una) pairs muted plum and lavender.
Dropdown text follows the active palette so options stay readable on light and dark panels.

**Custom colors** is last in the palette menu. Use the hue, saturation, and brightness
sliders or hex input to set the accent and panel color. **Panel transparency** goes up to
80%. The Appearance dialog stays opaque while the sample shows the chosen transparency.
At higher transparency, text and controls get a solid backing where needed for readability.
**High contrast** uses opaque panels. Tap **Apply** to save your changes.

The bottom of Settings includes **Engine information**, with measured renderer FPS updated
once per second, a summary of MilkDrop's projectM patches, and the upstream master version
and full commit recorded for this APK. These identify the source actually built, rather than
a newer upstream revision that the installed app does not contain. FPS describes the local
renderer; it does not measure a casting receiver's playback rate.

The app requires Android 5.0 (API 21) or newer. Local visualization requires a GPU
with working OpenGL ES 3.0 support; devices without it can switch to Live Receiver
if they have a compatible AVC decoder.
The unified APK includes 32-bit and 64-bit ARM and x86 builds. New installations default
to Auto quality; saved quality and mesh choices are retained across launches.

### TVs and projectors

MilkDrop appears in the Android TV launcher. While the UI is hidden, the remote provides
these shortcuts: OK shows controls, Left selects the previous preset, Right selects the next
preset, Down toggles shuffle, and Up opens the preset list. A held shortcut acts once per press.

On TVs, controls and panel contents stay within a safe margin to avoid clipping
from overscan. Settings opens with its toolbar visible and **Close** focused.
The visualizer still fills the screen.

With the UI visible, arrows move between controls and OK activates the focused control.
Hold OK on the control bar to hide it. Settings, preset rows, favourite
and hide buttons, and sliders are accessible with the D-pad. Left/right adjusts a focused
slider. Back closes the current panel, then hides controls; another Back exits. Menu is an
optional shortcut to Settings. Controls show a white outline when focused.

In the preset list, Left/Right moves across Search, Favourites and Close when the keyboard is
closed. Down enters the list, Up/Down browses presets, and OK selects a preset or activates
a button. Select Search with OK to type; while the keyboard is open, arrows keep their normal
editing behavior. In Settings, Up/Down moves between controls, Left/Right moves between
options or adjusts a focused slider, and OK activates buttons and toggles.

Android version alone does not determine graphics support. For example, an Android 9
projector with a Mali-450 GPU reporting OpenGL ES 2.0 cannot run the current projectM renderer.
Startup now checks the advertised graphics version and probes an ES 3 context before
starting projectM or requesting permissions. Unsupported devices show an explanation and
a remote-accessible Close app button. This does not add an OpenGL ES 2 renderer. A compatible
Android TV device connected over HDMI can provide the rendering for an older projector.

All settings, and the preset that was showing, are remembered across launches. The preset list
is cached, so the app resumes within a moment of opening; it rescans the presets folder in the
background and picks up added or removed presets automatically.

## HDR output

Enable **HDR output** after **Screen-Dependent Render Mode** on Android 8 or newer
with an HDR10 display and a compatible 10-bit EGL surface. Switching modes replaces
only the renderer's display surface and keeps the current preset and renderer state.
MilkDrop's controls stay in SDR. Android still manages the physical panel's brightness
while HDR content is visible. MilkDrop uses SDR if HDR setup fails.

With HDR active and floating-point rendering available, MilkDrop preserves
above-white values from the final preset shader in a 16-bit floating-point
composite. The display curve compresses those highlights toward the calibrated
peak while preserving their color ratios. Cast output uses SDR.

Open **HDR Calibration** to set **Diffuse white** and **Peak brightness** with
the five test patches. Choose **Hide test pattern** to adjust **Highlight
compression** while watching the current preset. Higher compression rolls
bright highlights off more gradually toward the peak.

Preset switches initialize the incoming feedback buffers at their final size
and format before copying the outgoing preset's feedback. This applies in both
HDR and SDR. See [HDR rendering and preset feedback](Docs/HDR_RENDERING.md).

## Troubleshooting startup

After reinstalling, grant **All files access** again. Existing files in `MilkDropApp/` survive
uninstalling, but the storage permission does not. The app defers reading presets and ratings
until access is granted, then reloads them when you return from Settings. A denied file read
does not prevent startup, and ratings are not saved while storage access is denied.

If native library loading or projectM graphics initialization fails, the app shows **Unable to
start visuals on this device.** It stops rendering instead of using an invalid native instance.
projectM startup diagnostics are forwarded to Android Logcat under the `projectM` tag; library
loading and initialization failures are also logged under `MilkDropRenderer` and `MilkDropJNI`.

With the phone connected over adb, reproduce the issue and then save the log:

```bash
adb logcat -d > milkdrop-logcat.txt
```

Include the log, phone model, Android version, and selected audio source when reporting a crash.
Since CI fetches upstream `master` on every run, include the projectM commit shown in the CI log
as well. This helps distinguish a native startup failure from an audio or preset loading issue.

## Credits

- [OfficialIncubo](https://github.com/OfficialIncubo) — contributed most of what came after 1.1.0
  ([#3](https://github.com/samir-dahal/MilkDrop/pull/3)): BeatDrop-compatible audio analysis and
  rendering, many shader and preset compatibility fixes, visual casting (Google Cast, MilkDrop
  Live and Miracast), Android TV and remote support, touch swipe shortcuts, adaptive quality and
  the extra settings, and the GitHub Actions build.
- [projectM](https://github.com/projectM-visualizer/projectm) — the visualizer engine this app is
  built on.
- The preset-name word lists come from MilkDrop 2 Web by Ryan Geiss, via BeatDrop.
  [License and attribution](app/src/main/assets/milkdrop-profanity-license.txt)

## Licensing note

`libprojectM` and `projectm-playlist` are LGPL-2.1; this app links them as dynamically-loaded
shared libraries (`.so`), which keeps LGPL compliance straightforward. `projectm-eval` (vendored
inside the projectM submodule) is MIT-licensed.
