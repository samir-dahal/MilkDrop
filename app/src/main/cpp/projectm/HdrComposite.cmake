# Keep the normalized feedback and classic composite targets. Only the shader
# composite and the final presentation target receive floating-point color.
patch_projectm_copy(Renderer src/libprojectM/Renderer/RenderContext.hpp
    [=[    float time{0.0f};]=]
    [=[    bool hdrComposite{};
    float time{0.0f};]=]
)
configure_file(${INPUT_CONTEXT_HEADER} ${INPUT_CONTEXT_ROOT}/Renderer/RenderContext.hpp COPYONLY)

patch_projectm_copy(projectM_main src/libprojectM/ProjectM.hpp
    [=[    void RenderFrame(uint32_t targetFramebufferObject = 0);]=]
    [=[    void RenderFrame(uint32_t targetFramebufferObject = 0, int hdrFeedbackBits = 0);]=]
)
patch_projectm_copy(projectM_main src/libprojectM/ProjectM.cpp
    [=[void ProjectM::RenderFrame(uint32_t targetFramebufferObject /*= 0*/)]=]
    [=[void ProjectM::RenderFrame(uint32_t targetFramebufferObject, int hdrFeedbackBits)]=]
    [=[    m_targetColorBits = QueryColorBits(targetFramebufferObject);]=]
    [=[    m_targetColorBits = hdrFeedbackBits > 0 ? hdrFeedbackBits : QueryColorBits(targetFramebufferObject);]=]
    [=[    auto renderContext = GetRenderContext();

    if (m_transition != nullptr]=]
    [=[    auto renderContext = GetRenderContext();
    renderContext.hdrComposite = hdrFeedbackBits > 0;

    if (m_transition != nullptr]=]
)
patch_projectm_copy(MilkdropPreset src/libprojectM/MilkdropPreset/MilkdropPreset.hpp
    [=[    auto OutputTexture() const -> std::shared_ptr<Renderer::Texture> override;]=]
    [=[    auto OutputTexture() const -> std::shared_ptr<Renderer::Texture> override;
    std::unique_ptr<Renderer::Framebuffer> m_hdrComposite;
    bool m_hdrCompositeReady{};]=]
)
patch_projectm_copy(MilkdropPreset src/libprojectM/MilkdropPreset/MilkdropPreset.cpp
    [=[    m_finalComposite.Draw(m_state, m_perFrameContext);]=]
    [=[    m_hdrCompositeReady = false;
    if (renderContext.hdrComposite && m_finalComposite.HasCompositeShader())
    {
        if (!m_hdrComposite)
        {
            m_hdrComposite = std::make_unique<Renderer::Framebuffer>();
            m_hdrComposite->SetSize(renderContext.viewportSizeX, renderContext.viewportSizeY);
            m_hdrComposite->CreateColorAttachment(0, 0, GL_RGBA16F, GL_RGBA, GL_HALF_FLOAT);
        }
        m_hdrComposite->SetSize(renderContext.viewportSizeX, renderContext.viewportSizeY);
        m_hdrComposite->BindDraw(0);
        m_hdrCompositeReady = glCheckFramebufferStatus(GL_DRAW_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE;
    }
    else
    {
        m_hdrComposite.reset();
    }
    if (!m_hdrCompositeReady)
    {
        m_framebuffer.BindRead(m_currentFrameBuffer);
        m_framebuffer.BindDraw(m_previousFrameBuffer);
    }

    m_finalComposite.Draw(m_state, m_perFrameContext);

    if (m_hdrCompositeReady)
    {
        // Leave the normalized scratch image populated just as in an SDR frame.
        // Screen copies and transitions sample the float image through OutputTexture.
        m_hdrComposite->BindRead(0);
        m_framebuffer.BindDraw(m_previousFrameBuffer);
        const auto width = renderContext.viewportSizeX;
        const auto height = renderContext.viewportSizeY;
        glBlitFramebuffer(0, 0, width, height, 0, 0, width, height, GL_COLOR_BUFFER_BIT, GL_NEAREST);
    }]=]
    [=[    // the composited image is always stored in the "current" framebuffer after a frame is rendered.]=]
    [=[    if (m_hdrCompositeReady)
    {
        return m_hdrComposite->GetColorAttachmentTexture(0, 0);
    }
    // The normalized composite is in the current framebuffer after a frame.]=]
)

patch_projectm_copy(projectM_main src/libprojectM/ProjectMCWrapper.cpp
    [=[#include "ProjectMCWrapper.hpp"]=]
    [=[#include "ProjectMCWrapper.hpp"

extern "C" PROJECTM_EXPORT void milkdrop_render_hdr_frame(projectm_handle instance, uint32_t framebuffer, int feedbackBits)
{
    reinterpret_cast<libprojectM::projectMWrapper*>(instance)->RenderFrame(framebuffer, feedbackBits);
}]=]
)

# A low-precision sampler can lose range even when both textures are FP16.
patch_projectm_copy(Renderer src/libprojectM/Renderer/CopyTexture.cpp
    [=[uniform sampler2D texture_sampler;]=]
    [=[uniform highp sampler2D texture_sampler;]=]
    [=[out vec4 color;]=]
    [=[out highp vec4 color;]=]
)
patch_projectm_copy(Renderer src/libprojectM/Renderer/TransitionShaderManager.cpp
    [=[    fragmentShaderSource.append(kTransitionShaderHeaderGlsl330);]=]
    [=[    fragmentShaderSource.append("precision highp sampler2D;\n");
    fragmentShaderSource.append(kTransitionShaderHeaderGlsl330);]=]
)
