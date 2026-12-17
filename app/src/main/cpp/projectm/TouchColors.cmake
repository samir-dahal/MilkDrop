# MilkDrop encodes a gesture-owned RGB tint in the point ID. Plain point indices
# still use projectM's palette for callers of the original touch API.
patch_projectm_copy(Renderer src/libprojectM/Renderer/TouchRenderer.cpp
    [=[void TouchRenderer::GetTouchColor(int index, float& r, float& g, float& b)
{]=]
    [=[void TouchRenderer::GetTouchColor(int index, float& r, float& g, float& b)
{
    constexpr int packedColorFlag = 0x01000000;
    if (index >= packedColorFlag && index < 2 * packedColorFlag)
    {
        r = static_cast<float>((index >> 16) & 255) / 255.0f;
        g = static_cast<float>((index >> 8) & 255) / 255.0f;
        b = static_cast<float>(index & 255) / 255.0f;
        return;
    }]=]
)
