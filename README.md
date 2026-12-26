<h1 align="center">MilkDrop Visualizer for Android</h1>

<p align="center">
  Classic MilkDrop visuals that react to the audio playing on your phone, tablet, or TV.
</p>

<p align="center">
  <a href="https://github.com/samir-dahal/MilkDrop/releases/latest"><img src="https://img.shields.io/github/v/release/samir-dahal/MilkDrop?label=release" alt="Latest release" /></a>
  <a href="https://github.com/samir-dahal/MilkDrop/actions/workflows/build.yml"><img src="https://github.com/samir-dahal/MilkDrop/actions/workflows/build.yml/badge.svg?branch=main" alt="Build status" /></a>
  <img src="https://img.shields.io/badge/Android-5.0%2B-3DDC84?logo=android&logoColor=white" alt="Android 5.0 or newer" />
  <img src="https://img.shields.io/badge/OpenGL%20ES-3.0-5586A4" alt="OpenGL ES 3.0" />
</p>

<p align="center">
  <a href="https://github.com/samir-dahal/MilkDrop/releases/latest"><b>Download</b></a> ·
  <a href="#getting-started">Getting started</a> ·
  <a href="Docs/USER_GUIDE.md">User guide</a> ·
  <a href="#building-from-source">Build</a> ·
  <a href="CHANGELOG.md">Changelog</a>
</p>

<p align="center">
  <img src="Docs/screenshots/j3cp4qtsba9i1.jpeg" width="840" alt="Landscape view of a spinning globe preset with the dark purple theme and curved preset controls" />
</p>

MilkDrop renders MilkDrop and [projectM](https://github.com/projectM-visualizer/projectm) presets in real time, driven by music apps, browser audio, games, or the microphone. Presets and textures load from a folder on your device, so you can bring your own collection. The app is distributed as an APK, not through the Play Store.

> [!WARNING]
> **Android sideloading is getting harder.** Google plans to start expanding Android developer verification globally in January 2027, so installing an unregistered APK can require extra steps on certified devices. See [Google's rollout announcement](https://developer.android.com/blog/posts/android-developer-verification-2027). To keep independent apps easy to install, share the [Keep Android Open campaign](https://keepandroidopen.org/en/).

## Screenshots

<table>
  <tr>
    <td rowspan="2" width="30%"><img src="Docs/screenshots/3bt5h5psba9i1.jpeg" alt="Portrait view with blue waveforms, the preset title, and the bottom dock" /></td>
    <td width="70%"><img src="Docs/screenshots/ywmtue0tba9i1.jpeg" alt="Landscape view of a magenta fractal preset with a light lavender theme" /></td>
  </tr>
  <tr>
    <td width="70%"><img src="Docs/screenshots/c2gw8nx5ca9i1.jpeg" alt="Landscape view of a multicolored preset with a yellow theme and custom font" /></td>
  </tr>
</table>

<p align="center"><sub>The Wavluent interface in MilkDrop 3, with a portrait dock, curved landscape controls, color themes, and custom fonts.</sub></p>

## Features

- **Audio-reactive visuals.** Use internal audio, the microphone, or automatic switching between them. Stereo playback capture is available on Android 10 and newer.
- **Your preset library.** Search, favourite, hide, shuffle, and auto-advance through `.milk` presets, with image, GIF, WebP, and video textures.
- **Smooth transitions.** Use the built-in effects or add BeatDrop `.bdtrans` files.
- **Touch interaction.** Swipe between presets, draw waveforms with several fingers, or pinch and twist the visuals.
- **Casting.** Send visuals to MilkDrop Live on Android TV, Google Cast receivers, or Miracast and external displays.
- **TV support.** Control the app with a D-pad remote on Android TV and compatible projectors.
- **Personal appearance.** Choose from nine color palettes, light and dark modes, custom colors, and your own font.
- **Adjustable rendering.** Set the frame rate, quality, and mesh size, or turn on HDR10 output on supported displays.
- **Wallpaper and screensaver.** Run the visuals as an Android live wallpaper or screensaver.

## New in 3.0.1

Settings and Preset List account for screen cutouts, TV overscan, and the keyboard. Both panels use the same slide-and-fade animation on phones and Android TV. Open **Cast** from the visible controls to discover Wireless Display and MilkDrop Live receivers even when no Google Cast receiver is nearby.

The universal APK supports Android 5.0 and newer and bundles LibVLC for ARM and x86 in both 32-bit and 64-bit variants.

## Getting started

### Requirements

- Android 5.0 (API 21) or newer
- A GPU with OpenGL ES 3.0 for local visuals. Devices without it can still act as a MilkDrop Live receiver if they have a compatible AVC decoder.

### Install

1. Download the APK from the [latest release](https://github.com/samir-dahal/MilkDrop/releases/latest) and open it on your device.
2. Allow installation from your browser or file manager if Android asks.
3. Open MilkDrop and grant microphone and file access. MilkDrop needs file access to read your presets.

> [!NOTE]
> Updating from 2.2.0 or earlier? Uninstall the old version first, because it was signed with a different key. Your `MilkDropApp` folder is kept, but the app's settings are reset.

### Add presets

MilkDrop does not include presets. Download a pack:

- [Starter presets and textures](https://github.com/samir-dahal/MilkDrop/releases/download/v0.0.1/Presets_Textures.zip)
- [NestDrop's Cream of the Crop](https://github.com/projectM-visualizer/presets-cream-of-the-crop)
- [BeatDrop Resources](https://github.com/OfficialIncubo/BeatDrop-Music-Visualizer/tree/master/resources/Milkdrop2)
- [MilkDrop MegaPack](https://drive.google.com/file/d/1DlszoqMG-pc5v1Bo9x4NhemGPiwT-0pv/view?usp=drive_link)

MilkDrop creates these folders in internal storage after you grant file access. Extract the files into them:

```text
MilkDropApp/
├── presets/       .milk presets, including subfolders
├── textures/      images, GIFs, WebP, and videos used by presets
└── transitions/   optional BeatDrop .bdtrans files
```

### Basic controls

| Action | Touch | TV remote |
| --- | --- | --- |
| Show controls | Tap | OK |
| Previous preset | Swipe right | Left |
| Next preset | Swipe left | Right |
| Open the preset list | Swipe up | Up |
| Toggle shuffle | Swipe down | Down |

The remote shortcuts work while the controls are hidden. See the [user guide](Docs/USER_GUIDE.md#controls) for every control and setting.

## Documentation

| Guide | What it covers |
| --- | --- |
| [User guide](Docs/USER_GUIDE.md) | Controls, settings, casting, TV use, audio, and troubleshooting |
| [Preset textures](Docs/PRESET_TEXTURES.md) | Supported formats and video decoders |
| [Custom transitions](Docs/CUSTOM_TRANSITIONS.md) | Adding BeatDrop `.bdtrans` effects |
| [HDR rendering](Docs/HDR_RENDERING.md) | Requirements, calibration, and preset feedback |
| [Shader inputs](Docs/SHADER_INPUTS.md) and [functions](Docs/SHADER_FUNCTIONS.md) | Reference for preset authors |
| [Google Cast receiver](Docs/CAST_RECEIVER.md) | Registering and hosting the custom receiver |
| [Release builds](Docs/RELEASE_BUILD.md) | Building, signing, and publishing the APK |

## Building from source

You need JDK 17 and the Android SDK with NDK `27.0.12077973` and CMake `3.22.1`. Point `sdk.dir` in `local.properties` at your SDK, connect a device, and run:

```bash
git clone --recurse-submodules https://github.com/samir-dahal/MilkDrop.git
cd MilkDrop
./gradlew installDebug
```

The build compiles projectM from the submodule at `native/projectm`, using the commit recorded in this repository. CI and published releases use the latest upstream `master` instead. To do the same locally:

```bash
git submodule update --init --remote native/projectm
git -C native/projectm submodule update --init --recursive
```

For an optimized APK, single-architecture builds, or publishing, see [release builds](Docs/RELEASE_BUILD.md).

## Reporting a problem

[Open an issue](https://github.com/samir-dahal/MilkDrop/issues) with your device model, Android version, selected audio source, and the preset name if the problem affects only one. For a crash, attach a log:

```bash
adb logcat -d > milkdrop-logcat.txt
```

See [troubleshooting startup](Docs/USER_GUIDE.md#troubleshooting-startup) for common causes.

## Credits

- [projectM](https://github.com/projectM-visualizer/projectm) is the visualizer engine this app is built on.
- [OfficialIncubo](https://github.com/OfficialIncubo) contributed most of what came after 1.1.0 ([samir-dahal/MilkDrop#3](https://github.com/samir-dahal/MilkDrop/pull/3)): BeatDrop-compatible audio analysis and rendering, many shader and preset compatibility fixes, visual casting, Android TV and remote support, touch swipe shortcuts, adaptive quality and the extra settings, and the GitHub Actions build.
- The preset-name word lists come from MilkDrop 2 Web by Ryan Geiss, via BeatDrop. See the [license and attribution](app/src/main/assets/milkdrop-profanity-license.txt).

## Licensing

`libprojectM` and `projectm-playlist` are licensed under LGPL-2.1, and the app links them as dynamically loaded shared libraries (`.so`). `projectm-eval`, vendored inside the projectM submodule, is licensed under MIT. The [BeatDrop notice](app/src/main/assets/licenses/BeatDrop.txt) is included in the APK.
