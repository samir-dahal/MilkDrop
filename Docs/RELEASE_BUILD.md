# Building the release APK

The release APK is non-debuggable and builds native code with `CMAKE_BUILD_TYPE=Release`.
R8 removes unused code and resources in release builds. Keep rules preserve the JNI
bridge and the Google Cast options provider. Local builds use the Android debug signing key.
The Release workflow signs published APKs with the [release key](#release-signing-key).

## Requirements

- JDK 17, matching CI. Select it as Android Studio's Gradle JDK or set `JAVA_HOME`.
  Opening Android Studio's terminal does not necessarily select that JDK.
- Android SDK platform 35, NDK `27.0.12077973` and CMake `3.22.1`.
- Git and initialized recursive submodules. The first build needs network access
  to download dependencies and any missing SDK tools.

Use the repository's Gradle wrapper. Set `sdk.dir` in the untracked `local.properties`
file to your SDK location, using forward slashes on Windows, for example:

```properties
sdk.dir=C:/Users/YOUR_USER/AppData/Local/Android/Sdk
```

The unified APK includes `armeabi-v7a`, `arm64-v8a`, `x86` and `x86_64`. Devices need
Android 5.0 (API 21) or newer and working OpenGL ES 3.0 graphics for local rendering.
Devices without ES 3.0 can use Live Receiver with a compatible AVC decoder. Android 5–9 retain
mono Internal capture; optional stereo Internal capture requires Android 10+ and
system consent. See [audio capture details](SHADER_INPUTS.md).

## Feature requirements

- Local HDR output requires Android 8 or newer, an HDR10 display, and a driver
  that accepts a 10-bit BT.2020 PQ EGL surface. Floating-point composites also
  need a renderable RGBA16F framebuffer. The APK still installs on Android 5.0
  and newer. See [HDR rendering and preset feedback](HDR_RENDERING.md).
- The standard APK bundles Media3 ExoPlayer and LibVLC. The compact edition
  uses ExoPlayer and Android MediaPlayer. Android MediaPlayer is provided by the OS. See [preset textures](PRESET_TEXTURES.md) for format and decoder behavior.

## Build

Run from the repository root in PowerShell:

```powershell
# If needed, replace this example with your installed JDK 17 directory.
$env:JAVA_HOME = 'C:/path/to/jdk-17'
git submodule update --init --recursive
.\gradlew.bat --version
.\gradlew.bat :app:assembleRelease
```

Output: `app\build\outputs\apk\release\app-release.apk`

Release stack traces can be decoded with the matching
`app/build/outputs/mapping/release/mapping.txt`. Keep this file with each build when
investigating crashes; a mapping from another build is not interchangeable.
Both GitHub Actions build workflows upload this mapping as a separate artifact.

On Linux/macOS, use `./gradlew` instead of `.\gradlew.bat`.

Local submodule initialization uses the projectM commit recorded in the repository.
To deliberately update to upstream `master` before building:

```shell
git submodule update --init --remote native/projectm
git -C native/projectm submodule update --init --recursive
git -C native/projectm log -1 --format="projectM commit: %H %s"
```

Compatibility patches apply to build-directory copies of projectM. Upstream changes
can invalidate a patch and stop CMake configuration. Review the affected patch rather
than bypassing its source checks. Engine information in Settings identifies the
projectM version and commit actually compiled into the APK.

### Optional custom Google Cast receiver

By default, Google Cast uses Google's Default Media Receiver. To select a registered
MilkDrop web receiver, build with its eight-digit hexadecimal application ID:

```powershell
.\gradlew.bat :app:assembleRelease -PmilkdropCastReceiverAppId=YOUR_APP_ID
```

Replace `YOUR_APP_ID` with the registered ID. Alternatively set the environment variable
`MILKDROP_CAST_RECEIVER_APP_ID`; the Gradle property takes precedence. An empty ID uses
the default receiver; an invalid non-empty ID fails the build. See [receiver setup](CAST_RECEIVER.md)
for hosting and registration. This setting does not affect Miracast or the direct
Android MilkDrop Live receiver.

## GitHub Actions

The **Release** workflow (`.github/workflows/release.yml`) runs only when a version tag such
as `v2.2.0` (or `v2.2.0-rc.1` for a pre-release) is pushed. It does not run on ordinary pushes
or pull requests. It uses Java 17 and updates projectM to the latest upstream `master`,
logging the commit. A release can therefore use a newer engine than a local build of the
recorded revision; the commit is also written at the end of the release notes.

Set the repository Actions variable `MILKDROP_CAST_RECEIVER_APP_ID` to configure a custom
receiver. The workflow also checks the receiver JavaScript syntax.

### Release signing key

Published APKs are signed with one permanent key, registered to `com.milkdrop.visualizer` for
Android developer verification. A separate workflow job signs the APK and stops the release if
the certificate does not match the registered SHA-256 fingerprint in `release.yml`.

The workflow reads two repository Actions secrets:

| Secret | Value |
| --- | --- |
| `MILKDROP_KEYSTORE_BASE64` | The keystore file, encoded as Base64 |
| `MILKDROP_KEYSTORE_PASSWORD` | The keystore password |

The key alias is `milkdrop`. Keep the keystore out of the repository and back up both the file
and its password. Without them, new releases cannot update existing installations.

Releases up to 2.2.0 used other keys, so moving from one of them requires uninstalling the app
once. Local and CI test builds use debug keys and cannot update a published release in place.

### Publishing a release

1. In `app/build.gradle.kts`, raise `versionName` (for example `2.2.0`) and `versionCode`.
2. In `CHANGELOG.md`, rename the entries under `## [Unreleased]` to
   `## [2.2.0] - YYYY-MM-DD` and leave an empty `## [Unreleased]` above it.
3. Commit, then tag and push the tag:

   ```shell
   git tag v2.2.0
   git push origin main v2.2.0
   ```

The workflow stops within seconds, before building, if the tag is not a version, if it differs
from `versionName`, or if `CHANGELOG.md` has no section for it. Otherwise it builds the APK and
creates the release **MilkDrop 2.2.0** with:

- `MilkDrop-2.2.0.apk` attached to the release.
- The changelog section as the release notes, followed by the install and preset setup
  instructions from `.github/release-notes/install.md`. Edit that file to change the
  instructions for every later release.

If the workflow fails, fix the cause, delete the tag (`git tag -d v2.2.0` and
`git push origin :refs/tags/v2.2.0`), and tag again.

## Install on the phone

With the phone connected over adb (USB or wireless):

```powershell
adb install -r app\build\outputs\apk\release\app-release.apk
```

Or copy the APK to the phone and open it from a file manager.

### Switching between debug and release builds

Local builds of both variants share the application ID and the debug key. Published releases
use the release key. A matching key allows an in-place update that keeps settings. A different
key produces `INSTALL_FAILED_UPDATE_INCOMPATIBLE`. Prefer rebuilding with the original
key. If unavailable, uninstalling allows installation but removes private app data:

```powershell
adb uninstall com.milkdrop.visualizer
```

## What uninstalling removes

- **Kept:** `/storage/emulated/0/MilkDropApp/` (presets and textures). It lives in shared
  storage, not in the app's private folders. Its `favourites.txt` and `hidden.txt` also remain.
- **Removed:** private preferences, including audio, timing, quality, mesh and gesture
  choices, the last preset path, and the cached preset list.

Grant required permissions again after reinstalling. Installation alone does not create
the shared folders: on launch, after storage access is granted, MilkDrop creates missing
`presets/` and `textures/` folders without clearing existing contents. Denying access
defers creation and scanning. Grant access and return to the app to reload the library.
Presets and textures must be supplied separately.

## Debug build (for development)

```powershell
.\gradlew.bat :app:installDebug
```

Native code is optimized in both variants, but debug remains debuggable. Debugger attachment,
logging and build differences can affect performance; identical FPS is not guaranteed.

## v3.0.1 sideload build

Build and lint the signed universal APK from PowerShell:

```powershell
.\gradlew.bat :app:lintRelease :app:assembleRelease
```

Gradle writes one APK to `app/build/outputs/apk/release/app-release.apk`. It includes
`arm64-v8a`, `armeabi-v7a`, `x86`, and `x86_64`. It bundles LibVLC alongside
Media3 ExoPlayer and can use Android MediaPlayer.

The APK supports Android 5.0 and newer and keeps the existing application ID. A
matching signing key allows an in-place update from a lower version code. Version
3.0.1 uses version code 10 and the local Android debug key for sideloading. Track titles, artist names, and artwork
are temporarily removed, and the manifest omits Notification Access in all builds.
The playback buttons, Live Wallpaper, Daydream, and touch gestures remain available.

### Previous v3.0.0 APK and device checks

The signed release artifact, `MilkDrop-3.0.0.apk`, is
**81.36 MiB** (85,314,988 bytes) after lossless ZIP recompression. All 775 payload
entries matched the Gradle output byte for byte. Signature and alignment checks
passed with the same test key, Android 5.0 minimum, and LibVLC on all four ABIs.

- On an HDR10 device, keep a preset playing and switch **HDR output** on and off.
  Check that the preset continues playing and that the Settings controls stay in SDR.
  The panel's overall brightness can still respond to HDR content.
- Set **Video texture decoder** to **LibVLC** and play a preset that uses a
  widescreen clip. Check in both orientations that the preset receives the whole
  frame. Repeat using ExoPlayer with the same preset and clip to compare the framing.
- On Android 11 or newer, open **Cast** with a wireless display ready to pair. Allow
  Nearby devices or Location access when requested. Check that peers advertising wireless
  display receiver support appear by name below Google Cast receivers. Check that results
  added after the picker opens use the active font and theme. Tap a device marked
  **Pair in Settings** to complete pairing in Android, then return to MilkDrop. If a
  display is visible only in Android, use **Settings → Wireless display / Miracast…**.
  Check that an Android presentation display shows visuals while the phone keeps its
  controls, and that **Stop cast** returns to local playback.

### TV fixes build checks

Test with the same build installed on the phone and TV.

- On the Philips Ambilight UHD Android TV (2021/22), open and close **Settings**
  and **Preset list**. Both panels should slide and fade. Verify that headings,
  focus outlines, and edge controls stay visible, and that D-pad focus moves from
  the Settings toolbar to the first row.
- On a phone, repeat in portrait and landscape. Open the keyboard in Preset List
  and check that the search controls and results can still be reached.
- Reveal the controls with no receivers nearby and check that **Cast** is hidden.
  Allow wireless discovery from **Settings → Wireless display / Miracast…** if prompted.
  Make only a Wireless Display discoverable, then repeat with only a MilkDrop Live
  receiver. Check that either makes **Cast** appear. When Google Cast receivers
  are also available, they should appear first.
- Cast from the phone to the TV with the **MilkDrop Live** subtitle. Verify that the first frame
  appears on the TV, playback continues, and **Stop cast** restores local visuals.
  If the initial stream fails, check whether the lower-resolution retry displays
  video. The Philips black-screen fix still needs this hardware check.
- Load **martin - ice elamec disco mix** on Android and BeatDrop at matching
  aspect ratios and with the same audio. Compare the horizon and the texture
  below it. A parser regression check confirmed that the repaired shader
  generates the intended scalar horizon expression. The visual comparison
  still needs a device check.

### Casting touch checks

- Set **Multi-touch mode** to **Draw waveforms** on the sender and start a cast. Draw with two
  fingers on the phone, cross the cast status card, and lift one finger at a
  time. Check that the receiver shows both waveforms, then only the remaining
  finger's waveform. Check that drawing does not trigger preset swipes.
- Switch to **Zoom & Rotate** and try pinch and twist while casting. Enable
  **Swipe gestures** and verify that a single-finger swipe still changes
  presets. Tap **Stop cast** to confirm the status card button still works.

### Previous optimized universal test APK

The earlier optimized test APK measured **81.32 MiB**, a 3.4% reduction from
the measured Gradle output. This test artifact was produced after the Gradle
build by losslessly recompressing its ZIP entries, aligning the archive, and
signing it again with the same test key. The build command above produces the
standard Gradle package.

All 775 payload entries matched the original byte for byte. The optimized APK
passed signature and alignment checks and retains LibVLC on all four
architectures and the Android 5.0 minimum.

### Optional smaller builds

Set `-PmilkdropAbi=arm64-v8a` to package a single architecture with the full decoder
set. Accepted values are `arm64-v8a`, `armeabi-v7a`, `x86`, and `x86_64`.

Set `-PmilkdropCompactVideo=true` to omit LibVLC. This keeps ExoPlayer, Android
MediaPlayer, and GIF/WebP textures. Video coverage depends on the device's codecs.
Copy each output to a separate filename before building another configuration in
the same directory.

## Troubleshooting

Check `gradlew --version` for the JVM Gradle actually uses, and verify the SDK path and
exact NDK/CMake versions if configuration fails. Include the app commit, projectM commit
and full build error when reporting a failure. For device crashes, include the model,
Android version and Logcat; see [startup diagnostics](USER_GUIDE.md#troubleshooting-startup).

A successful build alone does not verify rendering parity, audio latency or compatibility
with a particular casting receiver.
