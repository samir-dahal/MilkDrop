# Join BeatDrop files with projectM's built-in transition pool.
target_sources(Renderer PRIVATE ${CMAKE_CURRENT_LIST_DIR}/CustomTransitions.cpp ${CMAKE_CURRENT_LIST_DIR}/TransitionCompiler.cpp)
target_include_directories(Renderer PRIVATE ${CMAKE_CURRENT_LIST_DIR})

option(MILKDROP_ASYNC_EGL_TRANSITIONS "Compile custom transitions in a shared GLES/EGL context" ${ANDROID})
if(MILKDROP_ASYNC_EGL_TRANSITIONS)
    find_library(MILKDROP_TRANSITION_EGL_LIBRARY EGL REQUIRED)
    find_package(Threads REQUIRED)
    target_compile_definitions(Renderer PRIVATE MILKDROP_ASYNC_EGL_TRANSITIONS)
    target_link_libraries(projectM PRIVATE ${MILKDROP_TRANSITION_EGL_LIBRARY} Threads::Threads)

    # The worker can log while an application updates projectM's global callback.
    patch_projectm_source(projectM_main src/libprojectM/Logging.cpp
        [=[#include <string>]=]
        [=[#include <mutex>
#include <string>

namespace {
std::mutex g_loggingConfigMutex;
}]=]
        [=[    m_globalCallback = callback;]=]
        [=[    const std::lock_guard<std::mutex> lock(g_loggingConfigMutex);
    m_globalCallback = callback;]=]
        [=[    m_globalLogLevel = logLevel;]=]
        [=[    const std::lock_guard<std::mutex> lock(g_loggingConfigMutex);
    m_globalLogLevel = logLevel;]=]
        [=[    if (m_globalLogLevel != LogLevel::NotSet)]=]
        [=[    const std::lock_guard<std::mutex> lock(g_loggingConfigMutex);
    if (m_globalLogLevel != LogLevel::NotSet)]=]
        [=[    return m_globalCallback;]=]
        [=[    const std::lock_guard<std::mutex> lock(g_loggingConfigMutex);
    return m_globalCallback;]=]
    )
endif()

patch_projectm_copy(Renderer src/libprojectM/Renderer/TransitionShaderManager.hpp
    [=[namespace libprojectM {]=]
    [=[namespace milkdrop {
class TransitionCompiler;
}

namespace libprojectM {]=]
    [=[    TransitionShaderManager();]=]
    [=[    TransitionShaderManager();
    ~TransitionShaderManager();

    void SetCustomTransitionDirectory(const std::string& directory);]=]
    [=[    std::random_device m_randomDevice;]=]
    [=[    std::unique_ptr<milkdrop::TransitionCompiler> m_customTransitions;

    std::random_device m_randomDevice;]=]
)

patch_projectm_copy(Renderer src/libprojectM/Renderer/TransitionShaderManager.cpp
    [=[#include "BuiltInTransitionsResources.hpp"]=]
    [=[#include "BuiltInTransitionsResources.hpp"
#include "TransitionCompiler.hpp"

#include <algorithm>]=]
    [=[    , m_mersenneTwister(m_randomDevice())
{
}]=]
    [=[    , m_customTransitions(std::make_unique<milkdrop::TransitionCompiler>(
          Shader::VersionHeaderWithDefaultPrecision() + kTransitionVertexShaderGlsl330))
    , m_mersenneTwister(m_randomDevice())
{
    m_transitionShaders.erase(std::remove(m_transitionShaders.begin(), m_transitionShaders.end(), nullptr),
                              m_transitionShaders.end());
}

TransitionShaderManager::~TransitionShaderManager() = default;

void TransitionShaderManager::SetCustomTransitionDirectory(const std::string& directory)
{
    m_customTransitions->SetDirectory(directory);
}]=]
    [=[    if (m_transitionShaders.empty())
    {
        return {};
    }

    return m_transitionShaders.at(m_mersenneTwister() % m_transitionShaders.size());]=]
    [=[    return m_customTransitions->Select(m_transitionShaders, m_mersenneTwister);]=]
)

patch_projectm_copy(Renderer src/libprojectM/Renderer/Shader.hpp
    [=[    static auto GetShaderLanguageVersion() -> GlslVersion;]=]
    [=[    static auto GetShaderLanguageVersion() -> GlslVersion;

    bool HasUniform(const char* name) const
    {
        return glGetUniformLocation(m_shaderProgram, name) >= 0;
    }]=]
)

patch_projectm_copy(Renderer src/libprojectM/Renderer/PresetTransition.hpp
    [=[    double m_lastFrameTime{};]=]
    [=[    int m_transitionFrame{};
    double m_lastFrameTime{};]=]
)

patch_projectm_copy(Renderer src/libprojectM/Renderer/PresetTransition.cpp
    [=[    m_transitionShader->SetUniformInt4("iRandFrame", {rand32(),
                                                      rand32(),
                                                      rand32(),
                                                      rand32()});]=]
    [=[    const glm::ivec4 frameRandom{rand32(), rand32(), rand32(), rand32()};
    m_transitionShader->SetUniformInt4("iRandFrame", frameRandom);

    // All custom shaders use bdTexsize to recover pixel-space coordinates.
    if (m_transitionShader->HasUniform("bdTexsize"))
    {
        const auto width = static_cast<float>(std::max(1, context.viewportSizeX));
        const auto height = static_cast<float>(std::max(1, context.viewportSizeY));
        const auto progress = static_cast<float>(std::clamp(linearProgress, 0.0, 1.0));
        m_transitionShader->SetUniformFloat4("bdTexsize", {width, height, 1.0f / width, 1.0f / height});
        m_transitionShader->SetUniformFloat4("bdTiming", {secondsSinceStart,
                                                          m_transitionFrame == 0 ? 0.0 : currentFrameTime - m_lastFrameTime,
                                                          context.fps, static_cast<float>(m_transitionFrame)});
        m_transitionShader->SetUniformFloat4("bdEasing", {std::log10(1.0f + 9.0f * progress),
                                                          (std::pow(10.0f, progress) - 1.0f) / 9.0f,
                                                          currentFrameTime, 0.0f});
        m_transitionShader->SetUniformFloat4("randStatic", glm::vec4(m_staticRandomValues & 65535));
        m_transitionShader->SetUniformFloat4("randFrame", glm::vec4(frameRandom & 65535));
        ++m_transitionFrame;
    }]=]
    [=[    oldPreset.OutputTexture()->Unbind(0);
    newPreset.OutputTexture()->Unbind(1);

    for (int i = 2; i < textureUnit; i++)
    {
        noiseDescriptors[i - 2].Unbind(textureUnit);
    }]=]
    [=[    oldPreset.OutputTexture()->Unbind(0);
    newPreset.OutputTexture()->Unbind(1);
    Sampler::Unbind(0);
    Sampler::Unbind(1);

    for (int i = 2; i < textureUnit; i++)
    {
        noiseDescriptors[i - 2].Unbind(i);
    }]=]
)

patch_projectm_copy(projectM_main src/libprojectM/ProjectM.hpp
    [=[    void LoadPresetFile(const std::string& presetFilename, bool smoothTransition);]=]
    [=[    void LoadPresetFile(const std::string& presetFilename, bool smoothTransition);
    void SetCustomTransitionDirectory(const std::string& directory);]=]
)
patch_projectm_copy(projectM_main src/libprojectM/ProjectM.cpp
    [=[void ProjectM::StartPresetTransition(std::unique_ptr<Preset>&& preset, bool hardCut)]=]
    [=[void ProjectM::SetCustomTransitionDirectory(const std::string& directory)
{
    m_transitionShaderManager->SetCustomTransitionDirectory(directory);
}

void ProjectM::StartPresetTransition(std::unique_ptr<Preset>&& preset, bool hardCut)]=]
)

target_sources(projectM_main PRIVATE ${CMAKE_CURRENT_LIST_DIR}/CustomTransitionApi.cpp)
set_source_files_properties(${CMAKE_CURRENT_LIST_DIR}/CustomTransitionApi.cpp
    TARGET_DIRECTORY projectM_main PROPERTIES COMPILE_DEFINITIONS projectM_api_EXPORTS)

# projectM includes these headers as Renderer/Foo.hpp. Put the patched layouts
# beside the qualified RenderContext header that the native targets already use.
foreach(TRANSITION_HEADER IN ITEMS Shader.hpp PresetTransition.hpp TransitionShaderManager.hpp)
    projectm_patched_path(Renderer ${PROJECTM_SOURCE_DIR}/src/libprojectM/Renderer/${TRANSITION_HEADER} TRANSITION_PATCHED_HEADER)
    configure_file("${TRANSITION_PATCHED_HEADER}" "${INPUT_CONTEXT_ROOT}/Renderer/${TRANSITION_HEADER}" COPYONLY)
endforeach()
