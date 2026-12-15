#include "BetaTextureAddress.hpp"
#include "CustomShape.hpp"
#include "PerFrameContext.hpp"

#include <Renderer/BlendMode.hpp>
#include <Renderer/TextureManager.hpp>

#include <cmath>

namespace libprojectM::MilkdropPreset {

void CustomShape::Draw(const PerFrameContext& perFrameContext, bool shaderWarp)
{
    if (m_additive)
    {
        DrawAdditive(perFrameContext, shaderWarp);
        return;
    }
    static constexpr float pi = 3.141592653589793f;

    if (!m_enabled)
    {
        return;
    }

    Renderer::BlendMode::SetBlendActive(true);

    auto& vertices = m_batchMesh.Vertices().Get();
    auto& colors = m_batchMesh.Colors().Get();
    auto& batchUVs = m_batchMesh.UVs().Get();
    auto& indices = m_batchMesh.Indices().Get();
    auto& borders = m_outlineBatchMesh.Vertices().Get();
    auto& borderColors = m_outlineBatchMesh.Colors().Get();
    vertices.clear(); colors.clear(); batchUVs.clear(); indices.clear();
    borders.clear(); borderColors.clear();
    auto& drawRanges = m_shapeDrawRanges;
    drawRanges.clear();
    uint32_t pendingFill = 0;
    const auto queueFill = [&]() {
        const auto end = static_cast<uint32_t>(indices.size());
        if (end > pendingFill) drawRanges.push_back({GL_TRIANGLES, pendingFill, end - pendingFill, true});
        pendingFill = end;
    };
    // Exact trig reuse for consecutive instances with the same polygon angles.
    // Equations still execute for every instance; no geometry or instance is omitted.
    int cachedSides = 0;
    float cachedAngle = 0.0f;
    float polygonCos[100], polygonSin[100];
    bool batchAdditive = false, batchTextured = false;
    GLint batchWrapX = GL_CLAMP_TO_EDGE, batchWrapY = GL_CLAMP_TO_EDGE;
    const bool useFeedback = m_image.empty() || (m_drawsInBackground &&
        m_presetState.renderContext.textureManager->GetTexture(m_image).Empty());
    const bool repeat = !m_image.empty() || (!m_presetState.blurTexture.IsRequired() &&
        (shaderWarp || *perFrameContext.wrap > 0.0001));
    const GLint fallbackX = !m_image.empty() || shaderWarp || m_presetState.blurTexture.IsRequired()
        ? (repeat ? GL_REPEAT : GL_CLAMP_TO_EDGE)
        : milkdrop::BetaTextureAddress(*perFrameContext.x_wrap_mode, repeat ? GL_REPEAT : GL_CLAMP_TO_EDGE);
    const GLint fallbackY = !m_image.empty() || shaderWarp || m_presetState.blurTexture.IsRequired()
        ? (repeat ? GL_REPEAT : GL_CLAMP_TO_EDGE)
        : milkdrop::BetaTextureAddress(*perFrameContext.y_wrap_mode, repeat ? GL_REPEAT : GL_CLAMP_TO_EDGE);
    bool imageAspectKnown = false;
    float imageAspect = 1.0f;
    const auto bindTexture = [&]() {
            auto shader = m_presetState.texturedShader.lock();
            shader->Bind();
            shader->SetUniformMat4x4("vertex_transformation", PresetState::orthogonalProjection);
            shader->SetUniformInt("texture_sampler", 0);

            // Textured shape, either main texture or texture from "image" key
            auto textureAspectY = m_presetState.renderContext.aspectY;
            // Reset for every instance: the shared shader must not inherit a named
            // image's alpha mode when the next shape uses feedback or a missing image.
            shader->SetUniformFloat("milkdrop_image_alpha", 0.0f);
            if (m_image.empty())
            {
                assert(!m_presetState.mainTexture.expired());
                const auto feedback = m_feedbackCapture ? m_feedbackCapture->Texture()
                    : m_presetState.mainTexture.lock();
                feedback->Bind(0);
            }
            else
            {
                auto desc = m_presetState.renderContext.textureManager->GetTexture(m_image);
                if (!desc.Empty())
                {
                    desc.Bind(0, *shader);
                    textureAspectY = 1.0f;
                    shader->SetUniformFloat("milkdrop_image_alpha", 1.0f);
                }
                else
                {
                    // No texture found, fall back to main texture.
                    assert(!m_presetState.mainTexture.expired());
                    const auto feedback = m_feedbackCapture ? m_feedbackCapture->Texture()
                    : m_presetState.mainTexture.lock();
                feedback->Bind(0);
                }
            }

            m_textureSampler.WrapAxes(batchWrapX, batchWrapY);
            m_textureSampler.Bind(0);

            return textureAspectY;
    };
    bool plainUniformsSet = false;
    const auto bindPlain = [&]() {
        auto shader = m_presetState.untexturedShader.lock();
        shader->Bind();
        if (!plainUniformsSet)
        {
            shader->SetUniformMat4x4("vertex_transformation", PresetState::orthogonalProjection);
            shader->SetUniformFloat("vertex_point_size", 1.0f);
            plainUniformsSet = true;
        }
    };
    const auto flushBatch = [&]() {
        if (indices.empty()) return;
        Renderer::BlendMode::SetBlendFunction(Renderer::BlendMode::Function::SourceAlpha,
            batchAdditive ? Renderer::BlendMode::Function::One : Renderer::BlendMode::Function::OneMinusSourceAlpha);
        if (batchTextured) bindTexture(); else bindPlain();
        m_batchMesh.SetUseUV(batchTextured);
        if (!batchAdditive) queueFill();
        m_batchMesh.Update();
        // Keep the existing compact additive batch path; ordered ranges are only
        // needed when source-over borders must interleave with the fills.
        if (batchAdditive) m_batchMesh.Draw();
        // Update leaves this VAO bound. Keep it bound across ordered draw ranges.
        bool activeTextured = batchTextured;
        glLineWidth(1);
#ifndef USE_GLES
        glEnable(GL_LINE_SMOOTH);
#endif
        for (const auto& range : drawRanges)
        {
            const bool useTexture = batchTextured && range.textured;
            if (useTexture != activeTextured)
            {
                if (useTexture) bindTexture(); else bindPlain();
                activeTextured = useTexture;
            }
            glDrawElements(range.primitive, static_cast<GLsizei>(range.count), GL_UNSIGNED_INT,
                reinterpret_cast<const void*>(static_cast<uintptr_t>(range.first) * sizeof(uint32_t)));
        }
        glBindTexture(GL_TEXTURE_2D, 0); Renderer::Sampler::Unbind(0);
        if (!borders.empty())
        {
            bindPlain();
            glLineWidth(1);
#ifndef USE_GLES
            glEnable(GL_LINE_SMOOTH);
#endif
            m_outlineBatchMesh.Indices().Resize(borders.size());
            m_outlineBatchMesh.Indices().MakeContinuous();
            m_outlineBatchMesh.Update(); m_outlineBatchMesh.Draw();
        }
        vertices.clear(); colors.clear(); batchUVs.clear(); indices.clear();
        borders.clear(); borderColors.clear();
        drawRanges.clear(); pendingFill = 0;
    };

    for (int instance = 0; instance < m_instances; instance++)
    {
        m_perFrameContext.LoadStateVariables(m_presetState, *this, instance);
        m_perFrameContext.ExecutePerFrameCode();

        int sides = static_cast<int>(*m_perFrameContext.sides);
        if (sides < 3)
        {
            sides = 3;
        }
        if (sides > 100)
        {
            sides = 100;
        }

        const bool additive = static_cast<int>(*m_perFrameContext.additive) != 0;
        const bool textured = static_cast<int>(*m_perFrameContext.textured) != 0;
        const auto wrapX = milkdrop::BetaTextureAddress(*m_perFrameContext.x_wrap_mode, fallbackX);
        const auto wrapY = milkdrop::BetaTextureAddress(*m_perFrameContext.y_wrap_mode, fallbackY);
        if (textured && useFeedback)
        {
            const glm::vec2 center{static_cast<float>(*m_perFrameContext.tex_cx),
                                   static_cast<float>(*m_perFrameContext.tex_cy)};
            const bool live = *m_perFrameContext.tex_capture != 0.0;
            if (m_betaFeedback || m_drawsInBackground || m_feedbackCapture || !live || center != glm::vec2(0.5f))
            {
                m_captureUsed = true;
                m_captureUpdate |= live;
                m_captureCenter = center;
            }
            if (m_drawsInBackground && !m_feedbackCapture) continue;
        }
        // Bound temporary storage without limiting preset instance/equation counts.
        if (additive != batchAdditive || textured != batchTextured ||
            (textured && (wrapX != batchWrapX || wrapY != batchWrapY)) ||
            vertices.size() >= 128 * 102 || borders.size() >= 128 * 100 * 8) flushBatch();
        batchAdditive = additive; batchTextured = textured;
        batchWrapX = wrapX; batchWrapY = wrapY;
        if (*m_perFrameContext.rad == 0.0 && !(*m_perFrameContext.border_a > 0.0001f)) continue;

        // Blend state is applied once when the ordered stream is flushed.

        auto& vertexData = m_fillMesh.Vertices();
        auto& colorData = m_fillMesh.Colors();

        vertexData[0] = Renderer::Point(static_cast<float>(*m_perFrameContext.x * 2.0 - 1.0),
                                        static_cast<float>(*m_perFrameContext.y * -2.0 + 1.0));

        // x = f*255.0 & 0xFF = (f*255.0) % 256
        // f' = x/255.0 = f % (256/255)
        // 1.0 -> 255 (0xFF)
        // 2.0 -> 254 (0xFE)
        // -1.0 -> 0x01

        // D3DCOLOR packs the double-valued equation result before interpolation.
        // Keep truncation toward zero and byte wrapping, including negative values.
        // Floating modulo alone changes opacity on every recursive feedback pass.
        const auto packedChannel = [](double value) -> float {
            const double scaled = value * 255.0;
            if (!std::isfinite(scaled)) return 0.0f;
            double byte = std::fmod(std::trunc(scaled), 256.0);
            if (byte < 0.0) byte += 256.0;
            return static_cast<float>(byte / 255.0);
        };
        colorData[0] = Renderer::Color(packedChannel(*m_perFrameContext.r),
                                      packedChannel(*m_perFrameContext.g),
                                      packedChannel(*m_perFrameContext.b),
                                      packedChannel(*m_perFrameContext.a));
        colorData[1] = Renderer::Color(packedChannel(*m_perFrameContext.r2),
                                      packedChannel(*m_perFrameContext.g2),
                                      packedChannel(*m_perFrameContext.b2),
                                      packedChannel(*m_perFrameContext.a2));

        const float polygonAngle = static_cast<float>(*m_perFrameContext.ang);
        if (!additive && (cachedSides != sides || cachedAngle != polygonAngle))
        {
            for (int i = 0; i < sides; ++i)
            {
                const float cornerProgress = static_cast<float>(i) / static_cast<float>(sides);
                const float angle = cornerProgress * pi * 2.0f + polygonAngle + pi * 0.25f;
                polygonCos[i] = cosf(angle);
                polygonSin[i] = sinf(angle);
            }
            cachedSides = sides; cachedAngle = polygonAngle;
        }
        for (int i = 1; i < sides + 1; i++)
        {
            const float cornerProgress = static_cast<float>(i - 1) / static_cast<float>(sides);
            const float angle = cornerProgress * pi * 2.0f + polygonAngle + pi * 0.25f;

            // Todo: There's still some issue with aspect ratio here, as everything gets squashed horizontally if Y > x.
            vertexData[i] = Renderer::Point(vertexData[0].X() + static_cast<float>(*m_perFrameContext.rad) * (additive ? cosf(angle) : polygonCos[i - 1]) * m_presetState.renderContext.aspectY,
                                            vertexData[0].Y() + static_cast<float>(*m_perFrameContext.rad) * (additive ? sinf(angle) : polygonSin[i - 1]));

            colorData[i] = colorData[1];
        }

        // Duplicate last vertex.
        vertexData[sides + 1] = vertexData[1];
        colorData[sides + 1] = colorData[1];

        m_fillMesh.SetUseUV(static_cast<int>(*m_perFrameContext.textured) != 0);

        if (textured)
        {
            if (!imageAspectKnown) { imageAspect = bindTexture(); imageAspectKnown = true; }
            auto& uvs = m_fillMesh.UVs();

            uvs[0] = Renderer::TextureUV(0.5f, 0.5f);

            for (int i = 1; i < sides + 1; i++)
            {
                const float cornerProgress = static_cast<float>(i - 1) / static_cast<float>(sides);
                const float angle = cornerProgress * pi * 2.0f + static_cast<float>(*m_perFrameContext.tex_ang) + pi * 0.25f;

                uvs[i] = Renderer::TextureUV(0.5f + 0.5f * cosf(angle) / static_cast<float>(*m_perFrameContext.tex_zoom) * imageAspect,
                                             1.0f - (0.5f - 0.5f * sinf(angle) / static_cast<float>(*m_perFrameContext.tex_zoom))); // Vertical flip required!
            }

            uvs[sides + 1] = uvs[1];
        }

        const auto base = static_cast<uint32_t>(vertices.size());
        for (int i = 0; i < sides + 2; ++i)
        {
            vertices.push_back(vertexData[i]); colors.push_back(colorData[i]);
            if (textured) batchUVs.push_back(m_fillMesh.UVs()[i]);
        }
        for (int i = 1; i <= sides; ++i)
        {
            indices.push_back(base); indices.push_back(base + i); indices.push_back(base + i + 1);
        }

        if (*m_perFrameContext.border_a > 0.0001f)
        {
            // Queue the fill before its source-over borders; never reorder instances.
            if (!additive) queueFill();
            // Outline positions are copied into the shared stream below.

            auto& points = m_outlineMesh.Vertices();

            for (int i = 0; i < sides; i++)
            {
                points[i] = m_fillMesh.Vertex(i + 1);
            }

            // Shader selection is deferred to the ordered draw stream.

            // Border colors and raster state are supplied by the stream.

            const auto iterations = static_cast<int>(*m_perFrameContext.thick) != 0 ? 4 : 1;

            // Need to use +/- 1.0 here instead of 2.0 used in Milkdrop to achieve the same rendering result.
            const auto incrementX = 1.0f / static_cast<float>(m_presetState.renderContext.viewportSizeX);
            const auto incrementY = 1.0f / static_cast<float>(m_presetState.renderContext.viewportSizeY);

            // If thick outline is used, draw the shape four times with slight offsets
            // (top left, top right, bottom right, bottom left).
            for (auto iteration = 0; iteration < iterations; iteration++)
            {
                switch (iteration)
                {
                    case 0:
                        break;

                    case 1:
                        for (auto j = 0; j < sides; j++)
                        {
                            points[j].SetX(points[j].X() + incrementX);
                        }
                        break;

                    case 2:
                        for (auto j = 0; j < sides; j++)
                        {
                            points[j].SetY(points[j].Y() + incrementY);
                        }
                        break;

                    case 3:
                        for (auto j = 0; j < sides; j++)
                        {
                            points[j].SetX(points[j].X() - incrementX);
                        }
                        break;
                }

                if (additive)
                {
                    const Renderer::Color color(packedChannel(*m_perFrameContext.border_r),
                        packedChannel(*m_perFrameContext.border_g), packedChannel(*m_perFrameContext.border_b),
                        packedChannel(*m_perFrameContext.border_a));
                    for (int i = 0; i < sides; ++i)
                    {
                        borders.push_back(points[i]); borders.push_back(points[(i + 1) % sides]);
                        borderColors.push_back(color); borderColors.push_back(color);
                    }
                }
                else
                {
                    const auto first = static_cast<uint32_t>(indices.size());
                    const auto start = static_cast<uint32_t>(vertices.size());
                    const Renderer::Color borderColor(packedChannel(*m_perFrameContext.border_r),
                        packedChannel(*m_perFrameContext.border_g), packedChannel(*m_perFrameContext.border_b),
                        packedChannel(*m_perFrameContext.border_a));
                    for (int i = 0; i < sides; ++i)
                    {
                        vertices.push_back(points[i]); colors.push_back(borderColor);
                        if (batchTextured) batchUVs.push_back(Renderer::TextureUV(0.0f, 0.0f));
                        indices.push_back(start + i);
                    }
                    drawRanges.push_back({GL_LINE_LOOP, first, static_cast<uint32_t>(sides), false});
                    pendingFill = static_cast<uint32_t>(indices.size());
                }
            }
        }
    }

    flushBatch();

    Renderer::Mesh::Unbind();
    Renderer::Shader::Unbind();

#ifndef USE_GLES
    glDisable(GL_LINE_SMOOTH);
#endif
    Renderer::BlendMode::SetBlendActive(false);
}

void CustomShape::DrawAdditive(const PerFrameContext& perFrameContext, bool shaderWarp)
{
    static constexpr float pi = 3.141592653589793f;

    if (!m_enabled)
    {
        return;
    }

    Renderer::BlendMode::SetBlendActive(true);

    auto& vertices = m_batchMesh.Vertices().Get();
    auto& colors = m_batchMesh.Colors().Get();
    auto& batchUVs = m_batchMesh.UVs().Get();
    auto& indices = m_batchMesh.Indices().Get();
    auto& borders = m_outlineBatchMesh.Vertices().Get();
    auto& borderColors = m_outlineBatchMesh.Colors().Get();
    vertices.clear(); colors.clear(); batchUVs.clear(); indices.clear();
    borders.clear(); borderColors.clear();
    bool batchAdditive = false, batchTextured = false;
    GLint batchWrapX = GL_CLAMP_TO_EDGE, batchWrapY = GL_CLAMP_TO_EDGE;
    const bool useFeedback = m_image.empty() || (m_drawsInBackground &&
        m_presetState.renderContext.textureManager->GetTexture(m_image).Empty());
    const bool repeat = !m_image.empty() || (!m_presetState.blurTexture.IsRequired() &&
        (shaderWarp || *perFrameContext.wrap > 0.0001));
    const GLint fallbackX = !m_image.empty() || shaderWarp || m_presetState.blurTexture.IsRequired()
        ? (repeat ? GL_REPEAT : GL_CLAMP_TO_EDGE)
        : milkdrop::BetaTextureAddress(*perFrameContext.x_wrap_mode, repeat ? GL_REPEAT : GL_CLAMP_TO_EDGE);
    const GLint fallbackY = !m_image.empty() || shaderWarp || m_presetState.blurTexture.IsRequired()
        ? (repeat ? GL_REPEAT : GL_CLAMP_TO_EDGE)
        : milkdrop::BetaTextureAddress(*perFrameContext.y_wrap_mode, repeat ? GL_REPEAT : GL_CLAMP_TO_EDGE);
    bool imageAspectKnown = false;
    float imageAspect = 1.0f;
    const auto bindTexture = [&]() {
            auto shader = m_presetState.texturedShader.lock();
            shader->Bind();
            shader->SetUniformMat4x4("vertex_transformation", PresetState::orthogonalProjection);
            shader->SetUniformInt("texture_sampler", 0);

            // Textured shape, either main texture or texture from "image" key
            auto textureAspectY = m_presetState.renderContext.aspectY;
            // Reset for every instance: the shared shader must not inherit a named
            // image's alpha mode when the next shape uses feedback or a missing image.
            shader->SetUniformFloat("milkdrop_image_alpha", 0.0f);
            if (m_image.empty())
            {
                assert(!m_presetState.mainTexture.expired());
                const auto feedback = m_feedbackCapture ? m_feedbackCapture->Texture()
                    : m_presetState.mainTexture.lock();
                feedback->Bind(0);
            }
            else
            {
                auto desc = m_presetState.renderContext.textureManager->GetTexture(m_image);
                if (!desc.Empty())
                {
                    desc.Bind(0, *shader);
                    textureAspectY = 1.0f;
                    shader->SetUniformFloat("milkdrop_image_alpha", 1.0f);
                }
                else
                {
                    // No texture found, fall back to main texture.
                    assert(!m_presetState.mainTexture.expired());
                    const auto feedback = m_feedbackCapture ? m_feedbackCapture->Texture()
                    : m_presetState.mainTexture.lock();
                feedback->Bind(0);
                }
            }

            m_textureSampler.WrapAxes(batchWrapX, batchWrapY);
            m_textureSampler.Bind(0);

            return textureAspectY;
    };
    bool plainUniformsSet = false;
    const auto bindPlain = [&]() {
        auto shader = m_presetState.untexturedShader.lock();
        shader->Bind();
        if (!plainUniformsSet)
        {
            shader->SetUniformMat4x4("vertex_transformation", PresetState::orthogonalProjection);
            shader->SetUniformFloat("vertex_point_size", 1.0f);
            plainUniformsSet = true;
        }
    };
    const auto flushBatch = [&]() {
        if (indices.empty()) return;
        Renderer::BlendMode::SetBlendFunction(Renderer::BlendMode::Function::SourceAlpha,
            batchAdditive ? Renderer::BlendMode::Function::One : Renderer::BlendMode::Function::OneMinusSourceAlpha);
        if (batchTextured) bindTexture(); else bindPlain();
        m_batchMesh.SetUseUV(batchTextured);
        m_batchMesh.Update(); m_batchMesh.Draw();
        glBindTexture(GL_TEXTURE_2D, 0); Renderer::Sampler::Unbind(0);
        if (!borders.empty())
        {
            bindPlain();
            glLineWidth(1);
#ifndef USE_GLES
            glEnable(GL_LINE_SMOOTH);
#endif
            m_outlineBatchMesh.Indices().Resize(borders.size());
            m_outlineBatchMesh.Indices().MakeContinuous();
            m_outlineBatchMesh.Update(); m_outlineBatchMesh.Draw();
        }
        vertices.clear(); colors.clear(); batchUVs.clear(); indices.clear();
        borders.clear(); borderColors.clear();
    };

    for (int instance = 0; instance < m_instances; instance++)
    {
        m_perFrameContext.LoadStateVariables(m_presetState, *this, instance);
        m_perFrameContext.ExecutePerFrameCode();

        int sides = static_cast<int>(*m_perFrameContext.sides);
        if (sides < 3)
        {
            sides = 3;
        }
        if (sides > 100)
        {
            sides = 100;
        }

        const bool additive = static_cast<int>(*m_perFrameContext.additive) != 0;
        const bool textured = static_cast<int>(*m_perFrameContext.textured) != 0;
        const auto wrapX = milkdrop::BetaTextureAddress(*m_perFrameContext.x_wrap_mode, fallbackX);
        const auto wrapY = milkdrop::BetaTextureAddress(*m_perFrameContext.y_wrap_mode, fallbackY);
        if (textured && useFeedback)
        {
            const glm::vec2 center{static_cast<float>(*m_perFrameContext.tex_cx),
                                   static_cast<float>(*m_perFrameContext.tex_cy)};
            const bool live = *m_perFrameContext.tex_capture != 0.0;
            if (m_betaFeedback || m_drawsInBackground || m_feedbackCapture || !live || center != glm::vec2(0.5f))
            {
                m_captureUsed = true;
                m_captureUpdate |= live;
                m_captureCenter = center;
            }
            if (m_drawsInBackground && !m_feedbackCapture) continue;
        }
        // Bound temporary storage without limiting preset instance/equation counts.
        if (additive != batchAdditive || textured != batchTextured ||
            (textured && (wrapX != batchWrapX || wrapY != batchWrapY)) ||
            vertices.size() >= 128 * 102 || borders.size() >= 128 * 100 * 8) flushBatch();
        batchAdditive = additive; batchTextured = textured;
        batchWrapX = wrapX; batchWrapY = wrapY;
        if (*m_perFrameContext.rad == 0.0 && !(*m_perFrameContext.border_a > 0.0001f)) continue;

        // Additive Drawing or Overwrite
        Renderer::BlendMode::SetBlendFunction(Renderer::BlendMode::Function::SourceAlpha,
                                              static_cast<int>(*m_perFrameContext.additive) != 0
                                                  ? Renderer::BlendMode::Function::One
                                                  : Renderer::BlendMode::Function::OneMinusSourceAlpha);

        auto& vertexData = m_fillMesh.Vertices();
        auto& colorData = m_fillMesh.Colors();

        vertexData[0] = Renderer::Point(static_cast<float>(*m_perFrameContext.x * 2.0 - 1.0),
                                        static_cast<float>(*m_perFrameContext.y * -2.0 + 1.0));

        // x = f*255.0 & 0xFF = (f*255.0) % 256
        // f' = x/255.0 = f % (256/255)
        // 1.0 -> 255 (0xFF)
        // 2.0 -> 254 (0xFE)
        // -1.0 -> 0x01

        // D3DCOLOR packs the double-valued equation result before interpolation.
        // Keep truncation toward zero and byte wrapping, including negative values.
        // Floating modulo alone changes opacity on every recursive feedback pass.
        const auto packedChannel = [](double value) -> float {
            const double scaled = value * 255.0;
            if (!std::isfinite(scaled)) return 0.0f;
            double byte = std::fmod(std::trunc(scaled), 256.0);
            if (byte < 0.0) byte += 256.0;
            return static_cast<float>(byte / 255.0);
        };
        colorData[0] = Renderer::Color(packedChannel(*m_perFrameContext.r),
                                      packedChannel(*m_perFrameContext.g),
                                      packedChannel(*m_perFrameContext.b),
                                      packedChannel(*m_perFrameContext.a));
        colorData[1] = Renderer::Color(packedChannel(*m_perFrameContext.r2),
                                      packedChannel(*m_perFrameContext.g2),
                                      packedChannel(*m_perFrameContext.b2),
                                      packedChannel(*m_perFrameContext.a2));

        for (int i = 1; i < sides + 1; i++)
        {
            const float cornerProgress = static_cast<float>(i - 1) / static_cast<float>(sides);
            const float angle = cornerProgress * pi * 2.0f + static_cast<float>(*m_perFrameContext.ang) + pi * 0.25f;

            // Todo: There's still some issue with aspect ratio here, as everything gets squashed horizontally if Y > x.
            vertexData[i] = Renderer::Point(vertexData[0].X() + static_cast<float>(*m_perFrameContext.rad) * cosf(angle) * m_presetState.renderContext.aspectY,
                                            vertexData[0].Y() + static_cast<float>(*m_perFrameContext.rad) * sinf(angle));

            colorData[i] = colorData[1];
        }

        // Duplicate last vertex.
        vertexData[sides + 1] = vertexData[1];
        colorData[sides + 1] = colorData[1];

        m_fillMesh.SetUseUV(static_cast<int>(*m_perFrameContext.textured) != 0);

        if (textured)
        {
            if (!imageAspectKnown) { imageAspect = bindTexture(); imageAspectKnown = true; }
            auto& uvs = m_fillMesh.UVs();

            uvs[0] = Renderer::TextureUV(0.5f, 0.5f);

            for (int i = 1; i < sides + 1; i++)
            {
                const float cornerProgress = static_cast<float>(i - 1) / static_cast<float>(sides);
                const float angle = cornerProgress * pi * 2.0f + static_cast<float>(*m_perFrameContext.tex_ang) + pi * 0.25f;

                uvs[i] = Renderer::TextureUV(0.5f + 0.5f * cosf(angle) / static_cast<float>(*m_perFrameContext.tex_zoom) * imageAspect,
                                             1.0f - (0.5f - 0.5f * sinf(angle) / static_cast<float>(*m_perFrameContext.tex_zoom))); // Vertical flip required!
            }

            uvs[sides + 1] = uvs[1];
        }

        const auto base = static_cast<uint32_t>(vertices.size());
        for (int i = 0; i < sides + 2; ++i)
        {
            vertices.push_back(vertexData[i]); colors.push_back(colorData[i]);
            if (textured) batchUVs.push_back(m_fillMesh.UVs()[i]);
        }
        for (int i = 1; i <= sides; ++i)
        {
            indices.push_back(base); indices.push_back(base + i); indices.push_back(base + i + 1);
        }

        if (*m_perFrameContext.border_a > 0.0001f)
        {
            // Source-over borders must stay between their own fill and the next fill.
            if (!additive) flushBatch();
            m_outlineMesh.Indices().Resize(sides);
            m_outlineMesh.Indices().MakeContinuous();

            auto& points = m_outlineMesh.Vertices();

            for (int i = 0; i < sides; i++)
            {
                points[i] = m_fillMesh.Vertex(i + 1);
            }

            bindPlain();

            glVertexAttrib4f(1,
                             packedChannel(*m_perFrameContext.border_r),
                             packedChannel(*m_perFrameContext.border_g),
                             packedChannel(*m_perFrameContext.border_b),
                             packedChannel(*m_perFrameContext.border_a));
            glLineWidth(1);
#ifndef USE_GLES
            glEnable(GL_LINE_SMOOTH);
#endif

            const auto iterations = static_cast<int>(*m_perFrameContext.thick) != 0 ? 4 : 1;

            // Need to use +/- 1.0 here instead of 2.0 used in Milkdrop to achieve the same rendering result.
            const auto incrementX = 1.0f / static_cast<float>(m_presetState.renderContext.viewportSizeX);
            const auto incrementY = 1.0f / static_cast<float>(m_presetState.renderContext.viewportSizeY);

            // If thick outline is used, draw the shape four times with slight offsets
            // (top left, top right, bottom right, bottom left).
            for (auto iteration = 0; iteration < iterations; iteration++)
            {
                switch (iteration)
                {
                    case 0:
                        break;

                    case 1:
                        for (auto j = 0; j < sides; j++)
                        {
                            points[j].SetX(points[j].X() + incrementX);
                        }
                        break;

                    case 2:
                        for (auto j = 0; j < sides; j++)
                        {
                            points[j].SetY(points[j].Y() + incrementY);
                        }
                        break;

                    case 3:
                        for (auto j = 0; j < sides; j++)
                        {
                            points[j].SetX(points[j].X() - incrementX);
                        }
                        break;
                }

                if (additive)
                {
                    const Renderer::Color color(packedChannel(*m_perFrameContext.border_r),
                        packedChannel(*m_perFrameContext.border_g), packedChannel(*m_perFrameContext.border_b),
                        packedChannel(*m_perFrameContext.border_a));
                    for (int i = 0; i < sides; ++i)
                    {
                        borders.push_back(points[i]); borders.push_back(points[(i + 1) % sides]);
                        borderColors.push_back(color); borderColors.push_back(color);
                    }
                }
                else
                {
                    m_outlineMesh.Update(); m_outlineMesh.Draw();
                }
            }
        }
    }

    flushBatch();

    Renderer::Mesh::Unbind();
    Renderer::Shader::Unbind();

#ifndef USE_GLES
    glDisable(GL_LINE_SMOOTH);
#endif
    Renderer::BlendMode::SetBlendActive(false);
}

} // namespace libprojectM::MilkdropPreset
