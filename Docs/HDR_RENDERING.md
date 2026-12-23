# HDR rendering and preset feedback

## Turn on and calibrate HDR

Enable **HDR output** after **Screen-Dependent Render Mode** in Settings. Local HDR
requires Android 8 or newer, an HDR10 display, and support for a 10-bit BT.2020 PQ
EGL surface. MilkDrop supports Android 5.0 and newer. It uses SDR when HDR setup
fails and sends SDR to cast receivers.

Open **HDR Calibration** below the toggle.

| Control | Effect |
| --- | --- |
| Diffuse white | Sets the reference white level in nits. |
| Peak brightness | Sets the peak luminance used by the output curve. |
| Highlight compression | Adjusts how strongly the curve rolls off bright highlights. The default is 100%, with a range of 50–200%. |

Use the five test patches to set diffuse white and peak brightness. Choose
**Hide test pattern** to watch the active preset while adjusting compression.
Switching between HDR and SDR keeps the preset and renderer state. Only the renderer's
EGL surface uses BT.2020 PQ. The activity window and its controls use SDR.
Android can still adjust physical panel brightness while the HDR surface is visible.

## Where floating point applies

On a driver that supports a renderable RGBA16F framebuffer, MilkDrop stores the
final preset shader composite and HDR presentation frame in 16-bit floating
point. This keeps RGB values above SDR white available through the final output
conversion. A common RGB gain compresses the brightest values toward the chosen
peak while preserving their color ratios. If RGBA16F is unavailable, the HDR
output curve uses the normalized composite.

Warp feedback, blur textures, and classic composite effects keep their
normalized formats. The extra highlight detail comes from values that reach
the final shader composite before clipping.

## Preset changes

The incoming preset initializes its feedback buffers after the renderer has
selected the first frame's dimensions and color format. MilkDrop then copies
the outgoing preset's pre-composite feedback into the previous-frame buffer at
the new viewport size. This order keeps a format change from discarding the starting
image and avoids scaling the copy with the display viewport. Both HDR and SDR
use the same handoff.

To compare highlight detail and feedback behavior, open **Goody - Lights in
the Sky**, hide the calibration pattern, and change **Highlight compression**.
Close the calibration panel, switch away and back with HDR on, then repeat with HDR off.
