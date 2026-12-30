# Custom preset transitions

MilkDrop creates `/storage/emulated/0/MilkDropApp/transitions/` on first launch after you grant **All files access**. Copy your BeatDrop `.bdtrans` files directly into that folder. Return to MilkDrop after adding, replacing, or removing files to refresh the list.

Every eligible smooth preset change picks at random from the built-in projectM effects and the custom files. Each file adds one entry. **Transition time** still controls the blend duration, and Instant and beat-triggered hard cuts switch immediately.

On Android, MilkDrop compiles custom shaders in a shared OpenGL ES context on a background thread. Built-in effects can play immediately. Custom effects join the selection after their programs are ready. Rescans reuse unchanged programs. An unreadable file, a file larger than 256 KiB, or a compile failure is skipped and logged.

## File format

Save the file as plain text with the `.bdtrans` extension. Optional metadata goes above the `code:` line. Everything below that line is HLSL, including helper functions and the `shader_body` entry point. Each pixel starts with `ret = tex2D(mainOld, uv).rgb`. Assign the output RGB to `ret` to replace it. Conditional branches that leave `ret` unassigned preserve the outgoing pixel. Use `ret = 0.0;` for intentional black output. At zero progress, MilkDrop shows the outgoing image without running the transition body.

```hlsl
name: Crossfade
author: Example
code:
shader_body
{
    float3 outgoing = tex2D(mainOld, uv).rgb;
    float3 incoming = tex2D(mainNew, uv).rgb;
    ret = lerp(outgoing, incoming, progressCosine);
}
```

| Input | Meaning |
| --- | --- |
| `uv`, `fragCoord` | Normalized coordinates and pixel coordinates, respectively, measured from the top left. |
| `mainOld`, `mainNew` | Outgoing and incoming frames. Sample them with `tex2D`. |
| `texsize` | Render width, height, reciprocal width, and reciprocal height. |
| `progressLinear`, `progressCosine`, `progressBicubic`, `progressLogarithmic`, `progressExponential` | Linear or eased progress through the blend. |
| `transitionDuration`, `time`, `timeDelta`, `globalTime` | Duration, elapsed blend time, time since the previous blend frame, and visualizer time, in seconds. |
| `fps`, `frame` | Frame rate and zero-based blend frame. |
| `randStatic`, `randFrame` | Four random values for the blend and four refreshed per frame, respectively. |
| `bass`, `mid`, `treb`, `bass_att`, `mid_att`, `treb_att` | Current and averaged audio band levels. |
| `noiseLQ`, `noiseMQ`, `noiseHQ`, `noiseVolLQ`, `noiseVolHQ` | Built-in noise samplers. Each also has a `Nearest` variant and a legacy `iNoise…` alias. |

## Native hosts

Android enables background compilation by default. A native host building these patches with OpenGL ES and EGL can set `MILKDROP_ASYNC_EGL_TRANSITIONS=ON` and provide a shareable EGL context. Other renderer backends compile custom effects lazily. An EGL host that cannot create the shared context keeps using the built-in effects.
