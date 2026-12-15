# Keep MilkDrop's ordered shape stream and its per-instance compatibility rules.
# The shared layout is introduced here so both the upstream preset and our draw
# implementation use the same class definition.
target_sources(MilkdropPreset PRIVATE ${CMAKE_CURRENT_LIST_DIR}/CustomShapeDraw.cpp)
patch_projectm_copy(MilkdropPreset src/libprojectM/MilkdropPreset/CustomShape.hpp
    [=[#include <Renderer/Mesh.hpp>]=]
    [=[#include <Renderer/Mesh.hpp>
#include <Renderer/Sampler.hpp>]=]
    [=[class CustomShape]=] [=[class PerFrameContext;
class CustomShape]=]
    [=[    void Draw();]=]
    [=[    void Draw(const PerFrameContext& perFrameContext, bool shaderWarp);]=]
    [=[    Renderer::Mesh m_batchMesh;]=]
    [=[    Renderer::Sampler m_textureSampler{GL_REPEAT, GL_LINEAR};
    void DrawAdditive(const PerFrameContext& perFrameContext, bool shaderWarp);

    struct ShapeDrawRange
    {
        GLenum primitive;
        uint32_t first;
        uint32_t count;
        bool textured;
    };
    std::vector<ShapeDrawRange> m_shapeDrawRanges;
    Renderer::Mesh m_fillMesh;
    Renderer::Mesh m_batchMesh;]=]
)
patch_projectm_copy(MilkdropPreset src/libprojectM/MilkdropPreset/CustomShape.cpp
    [=[    , m_batchMesh(Renderer::VertexBufferUsage::StreamDraw, true, false)]=]
    [=[    , m_fillMesh(Renderer::VertexBufferUsage::StreamDraw, true, false)
    , m_batchMesh(Renderer::VertexBufferUsage::StreamDraw, true, false)]=]
    [=[    m_batchMesh.SetRenderPrimitiveType(Renderer::Mesh::PrimitiveType::Triangles);]=]
    [=[    m_fillMesh.SetVertexCount(102);
    m_fillMesh.SetRenderPrimitiveType(Renderer::Mesh::PrimitiveType::TriangleFan);
    m_batchMesh.SetRenderPrimitiveType(Renderer::Mesh::PrimitiveType::Triangles);]=]
)
projectm_patched_path(MilkdropPreset "${PROJECTM_SOURCE_DIR}/src/libprojectM/MilkdropPreset/CustomShape.cpp" SHAPE_SOURCE)
file(READ "${SHAPE_SOURCE}" SHAPE_CONTENT)
string(FIND "${SHAPE_CONTENT}" "void CustomShape::Draw()" SHAPE_DRAW_START)
string(FIND "${SHAPE_CONTENT}" "} // namespace MilkdropPreset" SHAPE_DRAW_END)
if(SHAPE_DRAW_START LESS 0 OR SHAPE_DRAW_END LESS_EQUAL SHAPE_DRAW_START)
    message(FATAL_ERROR "CustomShape draw boundaries changed; revisit the MilkDrop shape renderer.")
endif()
string(SUBSTRING "${SHAPE_CONTENT}" 0 ${SHAPE_DRAW_START} SHAPE_PREFIX)
string(SUBSTRING "${SHAPE_CONTENT}" ${SHAPE_DRAW_END} -1 SHAPE_SUFFIX)
file(WRITE "${SHAPE_SOURCE}" "${SHAPE_PREFIX}${SHAPE_SUFFIX}")
patch_projectm_copy(MilkdropPreset src/libprojectM/MilkdropPreset/MilkdropPreset.cpp
    [=[        shape->Draw();]=]
    [=[        shape->Draw(m_perFrameContext, m_perPixelMesh.HasWarpShader());]=]
)
