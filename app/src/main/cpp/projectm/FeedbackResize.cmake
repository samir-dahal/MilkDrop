# Resize color feedback by resampling the previous texture before releasing it.
patch_projectm_source(Renderer src/libprojectM/Renderer/Framebuffer.cpp
    [=[    m_width = width;
    m_height = height;

    for (auto& attachments : m_attachments)]=]
    [=[    const int oldWidth = m_width;
    const int oldHeight = m_height;
    m_width = width;
    m_height = height;
    GLuint copyFramebuffer = 0;
    glGenFramebuffers(1, &copyFramebuffer);

    for (auto& attachments : m_attachments)]=]
    [=[            // Detach old texture, resize (destroys old and creates new), reattach new.]=]
    [=[            // Retain ownership until the resized attachment has received the old frame.
            const auto oldTexture = texture.second->Texture();
            // Detach old texture, resize (destroys old and creates new), reattach new.]=]
    [=[            glFramebufferTexture2D(GL_FRAMEBUFFER, texture.first, GL_TEXTURE_2D, texture.second->Texture()->TextureID(), 0);]=]
    [=[            glFramebufferTexture2D(GL_FRAMEBUFFER, texture.first, GL_TEXTURE_2D, texture.second->Texture()->TextureID(), 0);
            if (texture.first == GL_COLOR_ATTACHMENT0 && oldWidth > 0 && oldHeight > 0)
            {
                glBindFramebuffer(GL_READ_FRAMEBUFFER, copyFramebuffer);
                glFramebufferTexture2D(GL_READ_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, oldTexture->TextureID(), 0);
                glReadBuffer(GL_COLOR_ATTACHMENT0);
                glBindFramebuffer(GL_DRAW_FRAMEBUFFER, m_framebufferIds.at(attachments.first));
                glBlitFramebuffer(0, 0, oldWidth, oldHeight, 0, 0, width, height, GL_COLOR_BUFFER_BIT, GL_LINEAR);
                glBindFramebuffer(GL_FRAMEBUFFER, m_framebufferIds.at(attachments.first));
            }]=]
    [=[    glBindFramebuffer(GL_FRAMEBUFFER, 0);

    return true;]=]
    [=[    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    glDeleteFramebuffers(1, &copyFramebuffer);

    return true;]=]
)

# Keep the upstream blur source: the previous feedback image, including its
# shapes and waves. BeatDrop's BlurPasses also samples VS0 (the input to warp),
# even though its comment calls this the current post-warp frame. Sampling the
# new warp target instead erases the blur signal in presets with `ret = 0`.

# Initialize feedback after the first frame's size and format are known. Seeding
# during preset loading could use the display viewport and a temporary format.
patch_projectm_copy(MilkdropPreset src/libprojectM/MilkdropPreset/MilkdropPreset.hpp
    [=[        return m_framebuffer.GetColorAttachmentTexture(m_previousFrameBuffer, 0);]=]
    [=[        if (m_needsFeedbackInit)
        {
            return m_feedbackSeed;
        }
        return m_framebuffer.GetColorAttachmentTexture(m_previousFrameBuffer, 0);]=]
    [=[    int m_previousFrameBuffer{1};]=]
    [=[    bool m_needsFeedbackInit{true};
    std::shared_ptr<Renderer::Texture> m_feedbackSeed;
    int m_previousFrameBuffer{1};]=]
)
patch_projectm_copy(MilkdropPreset src/libprojectM/MilkdropPreset/MilkdropPreset.cpp
    [=[    UpdateColorFormat(Renderer::RenderTargetColorFormat(renderContext.targetColorBits));]=]
    [=[    UpdateColorFormat(Renderer::RenderTargetColorFormat(renderContext.targetColorBits));

    if (m_needsFeedbackInit)
    {
        glViewport(0, 0, renderContext.viewportSizeX, renderContext.viewportSizeY);
        glDisable(GL_SCISSOR_TEST);
        glDisable(GL_BLEND);
        glDisable(GL_CULL_FACE);
        glDisable(GL_DEPTH_TEST);
        glDisable(GL_STENCIL_TEST);
        glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
        constexpr GLfloat black[] = {0.0f, 0.0f, 0.0f, 0.0f};
        for (const int framebuffer : {m_previousFrameBuffer, m_currentFrameBuffer})
        {
            m_framebuffer.BindDraw(framebuffer);
            glClearBufferfv(GL_COLOR, 0, black);
        }
        if (m_feedbackSeed)
        {
            m_flipTexture.Draw(*renderContext.shaderCache, m_feedbackSeed, m_framebuffer, m_previousFrameBuffer);
            m_feedbackSeed.reset();
        }
        m_needsFeedbackInit = false;
    }]=]
    [=[    m_framebuffer.SetSize(renderContext.viewportSizeX, renderContext.viewportSizeY);

    // Render to previous framebuffer, as this is the image used to draw the next frame on.
    m_flipTexture.Draw(*renderContext.shaderCache, image, m_framebuffer, m_previousFrameBuffer);]=]
    [=[    // The source stays alive even if the outgoing preset is destroyed on a hard cut.
    m_feedbackSeed = image;
    m_needsFeedbackInit = true;]=]
    [=[void MilkdropPreset::DrawInitialImage(const std::shared_ptr<Renderer::Texture>& image, const Renderer::RenderContext& renderContext)]=]
    [=[void MilkdropPreset::DrawInitialImage(const std::shared_ptr<Renderer::Texture>& image, const Renderer::RenderContext&)]=]
)
