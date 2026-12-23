# Preset textures

Place textures in `MilkDropApp/textures/`. A preset references the filename without
its extension. For example, `sampler_clouds` refers to `clouds.mp4`. Presets can also
use these files in textured shapes and random texture slots. Existing still-image
textures use the same folder and naming rules.

## Choose a video decoder

Open **Settings** and find **Video texture decoder** after **Quality**. These
choices are included in the standard universal APK, which bundles LibVLC for
all four supported CPU architectures.

| Option | Behavior |
| --- | --- |
| Automatic | Tries ExoPlayer, LibVLC, then Android MediaPlayer. |
| ExoPlayer | Prioritizes Media3 ExoPlayer, which uses Android's available video decoders. |
| LibVLC | Prioritizes the bundled VideoLAN decoder. Useful for older containers and streams. |
| Android MediaPlayer | Prioritizes Android's built-in player. Format support varies by device. |

The compact APK offers ExoPlayer and Android MediaPlayer in that order. Formats that
need LibVLC require the standard APK.

An explicit choice is tried first, followed by the remaining decoders in Automatic
order. None requires a separate app. Video plays silently and loops. MilkDrop
chooses a random start for seekable clips longer than two minutes.

LibVLC fills the preset texture with the decoded frame. The preset controls how that
texture fits the visualizer. Bars encoded in the source video remain part of the frame.

## Recognized extensions

Animated images use `.gif` and `.webp`. Video lookup recognizes the following
extensions. Playback depends on the stream, decoder, and device.

```text
webm mkv flv vob ogv mng avi mts m2ts ts mov qt wmv yuv rm rmvb viv asf amv mp4
m4p mp2 mpe mpv mpg mpeg m2v m4v svi 3gp 3g2 mxf roq nsv f4v f4p f4a f4b
```

Files need a decodable, unprotected video stream. Raw YUV also needs frame parameters.

## When a texture fails

MilkDrop tries the other video decoders if the first decoder reports an error or
fails to deliver a frame. If all available decoders fail, it may try one random video
from the same folder. A failed GIF can try up to two other GIF files from its
folder. If no usable replacement is available, the texture can be blank or missing.
The app leaves the preset and texture files untouched.
