#pragma once

#include <memory>
#include <random>
#include <string>
#include <vector>

namespace libprojectM::Renderer {
class Shader;
}

namespace milkdrop {

class TransitionCompiler
{
public:
    using Program = std::shared_ptr<libprojectM::Renderer::Shader>;
    using Programs = std::vector<Program>;

    explicit TransitionCompiler(std::string vertexSource);
    ~TransitionCompiler();

    void SetDirectory(const std::string& directory);
    auto Select(const Programs& builtIns, std::mt19937& random) -> Program;

private:
    class Impl;
    std::unique_ptr<Impl> m_impl;
};

} // namespace milkdrop
