# The renderer owns the decoder alongside the texture, including retired presets
# that remain alive until a blend finishes.
target_include_directories(Renderer PRIVATE ${CMAKE_CURRENT_LIST_DIR})
target_sources(Renderer PRIVATE ${CMAKE_CURRENT_LIST_DIR}/AnimatedTexture.cpp)
find_library(MILKDROP_MEDIA_EGL EGL REQUIRED)
target_link_libraries(projectM PRIVATE ${MILKDROP_MEDIA_EGL})

patch_projectm_copy(Renderer src/libprojectM/Renderer/Texture.hpp
    [=[namespace libprojectM {]=]
    [=[namespace milkdrop { class AnimatedTexture; }

namespace libprojectM {]=]
    [=[    bool m_isUserTexture]=]
    [=[    std::shared_ptr<milkdrop::AnimatedTexture> m_animation;
    bool m_isUserTexture]=]
    [=[    auto IsUserTexture() const -> bool;]=]
    [=[    auto IsUserTexture() const -> bool;
    void AttachAnimation(std::shared_ptr<milkdrop::AnimatedTexture> animation) {
        m_animation = std::move(animation);
        m_hasMipmaps = true;
    }
    bool IsAnimated() const { return static_cast<bool>(m_animation); }]=]
)
patch_projectm_copy(Renderer src/libprojectM/Renderer/Texture.cpp
    [=[#include "Renderer/Texture.hpp"]=]
    [=[#include "Renderer/Texture.hpp"
#include "AnimatedTexture.hpp"]=]
    [=[void Texture::Bind(GLint slot, const Sampler::Ptr& sampler) const
{]=]
    [=[void Texture::Bind(GLint slot, const Sampler::Ptr& sampler) const
{
    if (m_animation) m_animation->Update();]=]
)
patch_projectm_copy(Renderer src/libprojectM/Renderer/TextureManager.hpp
    [=[".tga", ".bmp", ".dib"};]=]
    [=[".tga", ".bmp", ".dib",
        ".gif", ".webp", ".webm", ".mkv", ".flv", ".vob", ".ogv", ".mng", ".avi", ".mts", ".m2ts",
        ".ts", ".mov", ".qt", ".wmv", ".yuv", ".rm", ".rmvb", ".viv", ".asf", ".amv", ".mp4",
        ".m4p", ".mp2", ".mpe", ".mpv", ".mpg", ".mpeg", ".m2v", ".m4v", ".svi", ".3gp", ".3g2",
        ".mxf", ".roq", ".nsv", ".f4v", ".f4p", ".f4a", ".f4b"};]=]
)
patch_projectm_copy(Renderer src/libprojectM/Renderer/TextureManager.cpp
    [=[#include "Renderer/TextureManager.hpp"]=]
    [=[#include "Renderer/TextureManager.hpp"
#include "AnimatedTexture.hpp"]=]
    [=[        return m_textures.at(file.lowerCaseBaseName);
    }]=]
    [=[        return m_textures.at(file.lowerCaseBaseName);
    }

    if (auto animation = milkdrop::AnimatedTexture::Open(file.filePath))
    {
        auto texture = std::make_shared<Texture>(file.lowerCaseBaseName, animation->textureId,
            GL_TEXTURE_2D, animation->width, animation->height, true, false);
        texture->AttachAnimation(animation);
        m_textures[file.lowerCaseBaseName] = texture;
        m_textureStats.insert({file.lowerCaseBaseName, {static_cast<uint32_t>(4 * animation->width * animation->height)}});
        return texture;
    }]=]
    [=[stat.second.sizeBytes > 0 && stat.second.age > 1]=]
    [=[stat.second.sizeBytes > 0 && stat.second.age > 1 && !m_textures.at(stat.first)->IsAnimated()]=]
    [=[    // Clear file cache]=]
    [=[    // Release inactive decoder cache entries together.
    for (auto it = m_textures.begin(); it != m_textures.end();)
    {
        if (it->second->IsAnimated() && it->second.use_count() == 1 && m_textureStats.at(it->first).age > 1)
        {
            m_textureStats.erase(it->first);
            it = m_textures.erase(it);
        }
        else ++it;
    }

    // Clear file cache]=]
)
# Other targets include these headers through Renderer/ while renderer sources
# can include them directly. Keep both generated copies in sync.
foreach(HEADER IN ITEMS Texture.hpp TextureManager.hpp)
    projectm_patched_path(Renderer ${PROJECTM_SOURCE_DIR}/src/libprojectM/Renderer/${HEADER} PATCHED_MEDIA_HEADER)
    get_filename_component(MEDIA_HEADER_DIR ${PATCHED_MEDIA_HEADER} DIRECTORY)
    file(MAKE_DIRECTORY ${MEDIA_HEADER_DIR}/Renderer)
    configure_file(${PATCHED_MEDIA_HEADER} ${MEDIA_HEADER_DIR}/Renderer/${HEADER} COPYONLY)
endforeach()
