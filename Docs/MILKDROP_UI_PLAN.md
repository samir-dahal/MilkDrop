# MilkDrop interface plan

Keep the visualizer full screen and bring controls into view on demand. The projectM Pro references illustrate which things people want to reach quickly, especially the active preset, playback, and graphics settings. Use MilkDrop’s own layout, colors, and icon prompts.

## Startup and first use

- Show a compact MilkDrop welcome card over the visualizer on first launch. Cover tap to reveal controls, swipes for preset navigation, and the two touch modes. On TV, use the same card with OK and D-pad instructions.
- After Continue and any Android permission dialogs, briefly show a centered in-app hint over the running visual. Use “Tap to show controls” on touch devices and “Press OK to show controls” on TV. Dismiss it when controls open or after a short timeout.
- On later launches, go straight to the last preset when available. Show progress while the library is loading.

## Visualizer

- **Portrait** · Place a compact dock along the lower edge. Its first row shows the active preset as a button that opens the library at that entry, with favourite and lock actions beside it. Place playback controls in a second row and show the track title and artwork when enabled in the full build.
- **Landscape and TV** · Put the preset and playback actions in a side rail with a consistent vertical focus order. Leave the picture readable behind the rail and use a solid high-contrast focus outline that survives bright presets.
- **Immersive view** · Keep tap to reveal controls and the existing remote shortcuts. Keep the optional FPS display near the upper edge. Give the temporary track announcement its own space in the visual, where it can shrink into the preset feedback over four seconds.
- **Appearance** · Use graphite panels, a restrained sea-glass accent, compact typography, and short corners. Let the moving preset supply the strongest colors. Use the same focus treatment for touch, keyboard, and TV navigation.

## Library and Settings

- Keep the library search visible and preserve query, favourites filter, list position, and remote focus when returning to the visualizer. Show the selected preset and its available actions in the same row.
- Use the same Settings layout from the app, Live Wallpaper, and Daydream. System entry points start at the top on a black background. Group controls into Visuals, Audio, Input, Displays, and Wallpaper &amp; screensaver. Keep Show FPS directly below Screen-Dependent Render Mode. In the full build, place track info and album art together with a single Notification Access entry. The sideload build shows playback buttons.
- Use the library to choose a single wallpaper or screensaver preset. Put the candidate name beside Cancel and Use, then return to the same settings row. Android handles preview and confirmation when setting a wallpaper.
- Explain gestures and permission-dependent features in context. A short Controls help page can cover touch and remote shortcuts together.

## Accessibility and rollout

1. Establish reusable XML view styles and colors with the current AndroidX dependencies and API 21 minimum. Test large text, narrow portrait, and landscape before moving controls.
2. Move the dock and library actions. Give each interactive target at least 48 dp, label icon-only controls, expose toggle and selection states, and preserve focus when a sheet closes. Ensure D-pad, OK, and Back can reach and dismiss every screen without gestures.
3. Group settings. Verify contrast over representative dark and bright presets, focus order with TalkBack and a TV remote, and disabled album-art state when track info is off. Honor the system animation preference when adding motion to the chrome.
4. Verify on an Android 5 GLES 3 device or emulator and on a current phone. Check phone and TV entry points, permission denial, rotation, reopening the app, cast playback, wallpaper preview and return, and touch inside the interactive screensaver.
