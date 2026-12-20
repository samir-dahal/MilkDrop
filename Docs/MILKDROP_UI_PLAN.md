# MilkDrop v3 interface plan

## Visual direction

Keep the preset full screen. Use graphite panels, a mint accent for active controls, and a quiet border to frame the interface. Add a low-opacity scrim behind the controls over bright visuals for consistent contrast. Let the preset supply the strongest colors.

Start with these colors and tune them on a device.

| Role | Color |
| --- | --- |
| App background | `#101318` |
| Panel | `#1B222B` |
| Primary text | `#F3F6F7` |
| Secondary text | `#B7C2C9` |
| Accent and focus | `#80E0C1` |
| Text on accent | `#102019` |

Use the Android system typeface, sentence-case labels, and a readable preset title. Carry the same icon style and spacing through the dock, library, and Settings.

### Color customization

Add **Settings → Appearance** with a live preview of the dock, a switch, and TV focus. Keep **Graphite + Mint** as the default. Offer a small set of matching palettes such as Slate + Sky, Graphite + Amber, and Plum + Lilac, plus **Custom accent** and **Restore defaults**.

For a custom accent, offer an accessible swatch grid and an optional hex field with a visible color preview. Use the accent for selected controls and highlights. Derive a readable text color for filled controls and use a contrasting outline for keyboard and TV focus when the accent is too close to the panel color.

Offer **High contrast** as a separate toggle with opaque panels and stronger outlines. Apply the saved palette across the app, including system-launched wallpaper and Daydream Settings. Keep the preset's colors independent of the UI theme. Use the same theme controls on Android 5 and newer.

## Startup and the controls hint

1. On first launch, show a compact **Welcome to MilkDrop** card. Explain three actions with an icon and a short label. Tap for controls, swipe for presets, and use two fingers for the selected touch mode. On TV, use OK and D-pad instructions.
2. **Continue** starts the existing Android permission flow. When it finishes and the visualizer is ready, show a centered in-app hint that says **Tap to show controls**. On TV it says **Press OK to show controls**.
3. Dismiss the hint when controls open or after a short timeout. Keep the same instructions in **Settings → Controls help**. Later launches resume the last available preset. During a library scan, show a compact loading status.

## Dock and side rail

- **Portrait** · Open a bottom dock with a tappable preset title, favourite and lock actions, and a second row for previous track, play or pause, and next track. Put Preset list and Settings within one tap. Keep Cast and the optional FPS counter near the top with visible separation.
- **Landscape and TV** · Use a side rail with the same actions. Start TV focus on the active preset. Move down the rail in reading order and restore focus to the control that opened a panel. Back closes the topmost panel before returning to the visualizer.
- **Full build** · Show track info and artwork in the dock when enabled. Keep the existing temporary track announcement clear of playback controls. The sideload build shows playback buttons and omits Notification Access.
- **Motion** · Reveal controls with a short fade and small slide, around 160–200 ms. Keep motion on the panels, with a steady visualizer underneath. Use immediate state changes when system animations are disabled. Keep the UI responsive while presets load.

## Preset list

Show a clear button in the search field when it contains text. Clearing the query
keeps the active favourites filter.

Keep search and the All and Favourites filters visible while the list scrolls. Tapping the active preset opens the library at that entry. Preserve the query, filter, scroll position, and focus when returning. Mark the current preset with an icon and a text or accessibility state so it stays recognizable without color.

Reuse the library for wallpaper and screensaver selection. Show the candidate preset above **Cancel** and **Use**. After confirmation, return to the same Settings row. Android handles wallpaper preview and confirmation.

## Settings

Use one scrollable layout with a persistent header and clear group labels.

| Group | Contents |
| --- | --- |
| Visuals | Preset timing, transitions, render quality, mesh, screen-dependent rendering, and FPS |
| Audio | Capture source, stereo capture, sensitivity, and FFT tuning |
| Controls | Touch mode, swipe gestures, playback preferences, and Controls help |
| Appearance | Palette, custom accent, high contrast, and a live preview |
| Fonts | Choose a .ttf or .otf file or reset to the system font directly below Colors and contrast in main Settings. Changes apply immediately. |
| Displays | Cast and wireless display |
| Wallpaper & screensaver | System launch actions, Single Visual Mode, and selected preset |

**Colors and contrast** shows one entry per adaptive palette. The mode picker below
it offers System, Light, and Dark. Reset keeps the selected mode. The Pink Thing
uses the light and dark palettes from the BeatDrop transition editor. The dark variant uses charcoal with a bright pink accent.
The light variant uses blush with a deep rose accent. Sirius uses golden ochre
with a light scarf-blue accent in dark mode and pale sun yellow with a deeper
blue accent in light mode. Yandere (Una) uses deep plum with a muted lavender
accent in dark mode and pale lavender with a muted plum accent in light mode.

Show the current value beside rows that open a picker. Keep switches for on or off settings and the existing Android capture consent flow. Put engine diagnostics at the end. Use this same screen from Live Wallpaper and Daydream, opening at the top on a black background.

## Accessibility checks

- Use at least 48 dp for touch targets. Let controls wrap or stack at large text sizes, including in narrow portrait.
- Label icon-only actions for TalkBack. Announce toggle and selection states. Keep focus order predictable across panels and make each action reachable with D-pad, OK, and Back.
- Check text and focus contrast over bright, dark, and fast-moving presets. Use an outline and a shape or icon for focus and selection.
- Keep gesture shortcuts optional for navigation. Provide visible controls and Controls help so discovery and navigation work with TalkBack, a keyboard, and a TV remote.

## Implementation order

1. Establish reusable Android XML styles, colors, focus indicators, and window inset handling. Keep the Android 5.0 minimum.
2. Build the first-run card, controls hint, and help entry. Verify the hint appears after permission dialogs.
3. Build the dock and side rail, then wire in preset-library state restoration and playback controls.
4. Regroup Settings and verify app, wallpaper, and Daydream entry points.
5. Test Android 5 on a GLES 3 device or emulator and a current Android phone. Cover large text, TalkBack, TV focus, rotation, reduced motion, permission denial, Cast, wallpaper preview, and interactive Daydream.
