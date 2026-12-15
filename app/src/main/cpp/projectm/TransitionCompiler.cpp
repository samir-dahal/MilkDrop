#include "TransitionCompiler.hpp"

#include "CustomTransitions.hpp"

#include <Logging.hpp>
#include <Renderer/Shader.hpp>

#include <algorithm>
#include <stdexcept>
#include <utility>

#if defined(MILKDROP_ASYNC_EGL_TRANSITIONS) && defined(USE_GLES)
#include <EGL/egl.h>

#include <chrono>
#include <condition_variable>
#include <map>
#include <mutex>
#include <optional>
#include <thread>
#ifdef __ANDROID__
#include <sys/resource.h>
#endif
#endif

namespace milkdrop {

namespace {

using libprojectM::Logging;
using libprojectM::Renderer::Shader;
using Program = TransitionCompiler::Program;
using Programs = TransitionCompiler::Programs;

auto Compile(const std::string& vertexSource, const std::filesystem::path& path) -> Program
{
    try
    {
        const auto fragmentSource = TranslateCustomTransition(path);
        auto shader = std::make_shared<Shader>();
        shader->CompileProgram(vertexSource, fragmentSource);
        return shader;
    }
    catch (const std::exception& error)
    {
        LOG_WARN("[CustomTransition] " + path.filename().u8string() + ": " + error.what());
        return {};
    }
}

auto PickIndex(size_t count, std::mt19937& random) -> size_t
{
    return std::uniform_int_distribution<size_t>(0, count - 1)(random);
}

#if defined(MILKDROP_ASYNC_EGL_TRANSITIONS) && defined(USE_GLES)

struct ShareContext
{
    EGLDisplay display{eglGetCurrentDisplay()};
    EGLContext parent{eglGetCurrentContext()};
    EGLint configId{};

    bool QueryConfig()
    {
        return display != EGL_NO_DISPLAY && parent != EGL_NO_CONTEXT &&
               eglQueryContext(display, parent, EGL_CONFIG_ID, &configId) == EGL_TRUE;
    }
};

// Lives on the worker. EGL objects and every cached GL program are released there.
class CompilerContext
{
public:
    explicit CompilerContext(ShareContext share)
        : m_display(share.display)
    {
        const EGLint configAttributes[] = {EGL_CONFIG_ID, share.configId, EGL_NONE};
        const EGLint contextAttributes[] = {EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE};
        EGLConfig config{};
        EGLint count{};
        if (!eglBindAPI(EGL_OPENGL_ES_API) ||
            !eglChooseConfig(m_display, configAttributes, &config, 1, &count) || count != 1)
            return;

        m_context = eglCreateContext(m_display, config, share.parent, contextAttributes);
        if (m_context == EGL_NO_CONTEXT)
            return;

        const EGLint surfaceAttributes[] = {EGL_WIDTH, 1, EGL_HEIGHT, 1, EGL_NONE};
        m_surface = eglCreatePbufferSurface(m_display, config, surfaceAttributes);
        if (m_surface != EGL_NO_SURFACE &&
            eglMakeCurrent(m_display, m_surface, m_surface, m_context))
        {
            m_current = true;
            return;
        }

        // Some window configurations only support a surfaceless shared context.
        m_current = eglMakeCurrent(m_display, EGL_NO_SURFACE, EGL_NO_SURFACE, m_context) == EGL_TRUE;
    }

    ~CompilerContext()
    {
        if (m_current)
            eglMakeCurrent(m_display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        if (m_surface != EGL_NO_SURFACE)
            eglDestroySurface(m_display, m_surface);
        if (m_context != EGL_NO_CONTEXT)
            eglDestroyContext(m_display, m_context);
        eglReleaseThread();
    }

    bool IsCurrent() const { return m_current; }

private:
    EGLDisplay m_display;
    EGLContext m_context{EGL_NO_CONTEXT};
    EGLSurface m_surface{EGL_NO_SURFACE};
    bool m_current{};
};

struct CachedProgram
{
    std::filesystem::file_time_type modified;
    uintmax_t size;
    Program program;
};

#endif

} // namespace

#if defined(MILKDROP_ASYNC_EGL_TRANSITIONS) && defined(USE_GLES)

class TransitionCompiler::Impl
{
public:
    explicit Impl(std::string vertexSource) : m_vertexSource(std::move(vertexSource)) {}

    ~Impl()
    {
        {
            const std::lock_guard<std::mutex> lock(m_mutex);
            m_stopping = true;
            m_ready.reset();
        }
        m_changed.notify_one();
        if (m_worker.joinable())
            m_worker.join();
    }

    void SetDirectory(const std::string& directory)
    {
        if (!m_worker.joinable())
        {
            if (directory.empty())
                return;
            ShareContext share;
            if (!share.QueryConfig())
            {
                LOG_WARN("[CustomTransition] No current EGL context for background compilation");
                return;
            }
            m_worker = std::thread([this, share] {
                try
                {
                    Run(share);
                }
                catch (const std::exception& error)
                {
                    LOG_WARN(std::string("[CustomTransition] Worker stopped: ") + error.what());
                }
            });
        }

        {
            const std::lock_guard<std::mutex> lock(m_mutex);
            m_request = directory;
        }
        m_changed.notify_one();
    }

    auto Select(const Programs& builtIns, std::mt19937& random) -> Program
    {
        std::shared_ptr<const Programs> ready;
        {
            // Rendering can continue with a built-in even during publication.
            const std::unique_lock<std::mutex> lock(m_mutex, std::try_to_lock);
            if (lock.owns_lock())
                ready = m_ready;
        }
        const auto count = builtIns.size() + (ready ? ready->size() : 0);
        if (!count)
            return {};
        const auto index = PickIndex(count, random);
        return index < builtIns.size() ? builtIns[index] : (*ready)[index - builtIns.size()];
    }

private:
    using Cache = std::map<std::filesystem::path, CachedProgram>;

    void Run(ShareContext share)
    {
#ifdef __ANDROID__
        setpriority(PRIO_PROCESS, 0, 10);
#endif
        CompilerContext context(share);
        if (!context.IsCurrent())
        {
            LOG_WARN("[CustomTransition] Unable to create a shared EGL context. Using built-in transitions.");
            return;
        }

        Cache cache;
        Programs retired;
        for (;;)
        {
            // A removed program can still be used by a blend already in progress.
            retired.erase(std::remove_if(retired.begin(), retired.end(),
                                        [](const Program& program) { return program.use_count() == 1; }),
                          retired.end());

            std::string directory;
            {
                std::unique_lock<std::mutex> lock(m_mutex);
                const auto pending = [this] { return m_stopping || m_request.has_value(); };
                if (retired.empty())
                    m_changed.wait(lock, pending);
                else
                    m_changed.wait_for(lock, std::chrono::milliseconds(250), pending);
                if (m_stopping)
                    return;
                if (!m_request)
                    continue;
                directory = std::move(*m_request);
                m_request.reset();
            }

            // Reuse programs for unchanged files. Leave the last completed pool
            // available until the new directory snapshot is ready.
            Cache updated;
            auto ready = std::make_shared<Programs>();
            bool interrupted = false;
            for (const auto& path : FindCustomTransitions(directory))
            {
                {
                    const std::lock_guard<std::mutex> lock(m_mutex);
                    if (m_stopping || (m_request && *m_request != directory))
                    {
                        interrupted = true;
                        break;
                    }
                }

                std::error_code error;
                const auto modified = std::filesystem::last_write_time(path, error);
                if (error)
                    continue;
                const auto size = std::filesystem::file_size(path, error);
                if (error)
                    continue;

                auto found = cache.find(path);
                if (found != cache.end() && found->second.modified == modified && found->second.size == size)
                {
                    updated.insert(cache.extract(found));
                }
                else
                {
                    updated.emplace(path, CachedProgram{modified, size, Compile(m_vertexSource, path)});
                }

                const auto& program = updated.at(path).program;
                if (program)
                    ready->push_back(program);
            }

            if (interrupted)
            {
                // A race with shutdown or a different directory leaves the old
                // published programs alive via the retirement pool.
                Retire(cache, retired);
                Retire(updated, retired);
                continue;
            }

            // OpenGL objects are shared, but commands are issued in a separate
            // context. Finish linking before exposing the new pool to rendering.
            glFinish();
            {
                const std::lock_guard<std::mutex> lock(m_mutex);
                if (!m_stopping && (!m_request || *m_request == directory))
                    m_ready = std::move(ready);
            }
            Retire(cache, retired);
            cache = std::move(updated);
        }
    }

    static void Retire(Cache& cache, Programs& retired)
    {
        for (auto& entry : cache)
        {
            if (entry.second.program)
                retired.push_back(std::move(entry.second.program));
        }
        cache.clear();
    }

    const std::string m_vertexSource;
    std::mutex m_mutex;
    std::condition_variable m_changed;
    std::optional<std::string> m_request;
    std::shared_ptr<const Programs> m_ready;
    bool m_stopping{};
    std::thread m_worker;
};

#else

// Without a shared EGL context (for example desktop GL/GLX), retain the
// existing lazy compile path. The app enables the EGL backend on Android.
class TransitionCompiler::Impl
{
public:
    explicit Impl(std::string vertexSource) : m_vertexSource(std::move(vertexSource)) {}

    void SetDirectory(const std::string& directory)
    {
        m_custom.clear();
        for (auto& path : FindCustomTransitions(directory))
            m_custom.push_back({std::move(path), {}});
    }

    auto Select(const Programs& builtIns, std::mt19937& random) -> Program
    {
        while (!builtIns.empty() || !m_custom.empty())
        {
            const auto index = PickIndex(builtIns.size() + m_custom.size(), random);
            if (index < builtIns.size())
                return builtIns[index];
            const auto entry = m_custom.begin() + (index - builtIns.size());
            if (!entry->program)
                entry->program = Compile(m_vertexSource, entry->path);
            if (entry->program)
                return entry->program;
            m_custom.erase(entry);
        }
        return {};
    }

private:
    struct Candidate
    {
        std::filesystem::path path;
        Program program;
    };
    const std::string m_vertexSource;
    std::vector<Candidate> m_custom;
};

#endif

TransitionCompiler::TransitionCompiler(std::string vertexSource)
    : m_impl(std::make_unique<Impl>(std::move(vertexSource)))
{
}

TransitionCompiler::~TransitionCompiler() = default;

void TransitionCompiler::SetDirectory(const std::string& directory)
{
    m_impl->SetDirectory(directory);
}

auto TransitionCompiler::Select(const Programs& builtIns, std::mt19937& random) -> Program
{
    return m_impl->Select(builtIns, random);
}

} // namespace milkdrop
