#include "CustomTransitions.hpp"

#include <Engine.h>
#include <GLSLGenerator.h>
#include <HLSLParser.h>
#include <HLSLTree.h>

#include <algorithm>
#include <fstream>
#include <iterator>
#include <regex>
#include <sstream>
#include <stdexcept>
#include <string_view>

namespace {

constexpr size_t MaxTransitionBytes = 256 * 1024;

constexpr std::string_view TransitionHeader = R"hlsl(
uniform float4 bdTexsize;
uniform float4 durationParams;
uniform float4 bdTiming;
uniform float4 bdEasing;
uniform float4 randStatic;
uniform float4 randFrame;
uniform float3 iBeatValues;
uniform float3 iBeatAttValues;

#define M_PI 3.14159265359
#define M_PI_2 6.28318530718
#define texsize bdTexsize
#define progressLinear durationParams.x
#define progressCosine durationParams.y
#define progressBicubic durationParams.z
#define transitionDuration durationParams.w
#define progressLogarithmic bdEasing.x
#define progressExponential bdEasing.y
#define globalTime bdEasing.z
#define time bdTiming.x
#define timeDelta bdTiming.y
#define fps bdTiming.z
#define frame int(bdTiming.w)
#define bass iBeatValues.x
#define mid iBeatValues.y
#define treb iBeatValues.z
#define bass_att iBeatAttValues.x
#define mid_att iBeatAttValues.y
#define treb_att iBeatAttValues.z

uniform sampler2D iChannel0;
uniform sampler2D iChannel1;
uniform sampler2D sampler_noise_lq;
uniform sampler2D sampler_pw_noise_lq;
uniform sampler2D sampler_noise_mq;
uniform sampler2D sampler_pw_noise_mq;
uniform sampler2D sampler_noise_hq;
uniform sampler2D sampler_pw_noise_hq;
uniform sampler3D sampler_noisevol_lq;
uniform sampler3D sampler_pw_noisevol_lq;
uniform sampler3D sampler_noisevol_hq;
uniform sampler3D sampler_pw_noisevol_hq;

#define mainOld iChannel0
#define mainNew iChannel1
#define all bdAll
#define noiseLQ sampler_noise_lq
#define noiseLQNearest sampler_pw_noise_lq
#define noiseMQ sampler_noise_mq
#define noiseMQNearest sampler_pw_noise_mq
#define noiseHQ sampler_noise_hq
#define noiseHQNearest sampler_pw_noise_hq
#define noiseVolLQ sampler_noisevol_lq
#define noiseVolLQNearest sampler_pw_noisevol_lq
#define noiseVolHQ sampler_noisevol_hq
#define noiseVolHQNearest sampler_pw_noisevol_hq
#define iNoiseLQ sampler_noise_lq
#define iNoiseLQNearest sampler_pw_noise_lq
#define iNoiseMQ sampler_noise_mq
#define iNoiseMQNearest sampler_pw_noise_mq
#define iNoiseHQ sampler_noise_hq
#define iNoiseHQNearest sampler_pw_noise_hq
#define iNoiseVolLQ sampler_noisevol_lq
#define iNoiseVolLQNearest sampler_pw_noisevol_lq
#define iNoiseVolHQ sampler_noisevol_hq
#define iNoiseVolHQNearest sampler_pw_noisevol_hq

#define shader_body void bdTransitionBody(float2 uv, float2 fragCoord, inout float3 ret)

bool bdAll(bool value) { return value; }
bool bdAll(bool2 value) { return value.x && value.y; }
bool bdAll(bool3 value) { return value.x && value.y && value.z; }
bool bdAll(bool4 value) { return value.x && value.y && value.z && value.w; }
)hlsl";

constexpr std::string_view TransitionFooter = R"hlsl(
float4 bdTransition(float4 pixel : SV_Position) : SV_Target0
{
    float2 fragCoord = float2(pixel.x, bdTexsize.y - pixel.y);
    float2 uv = fragCoord * bdTexsize.zw;
    if (progressLinear <= 0.0)
        return float4(tex2D(mainOld, uv).rgb, 1.0);
    float3 ret = float3(0.0, 0.0, 0.0);
    bdTransitionBody(uv, fragCoord, ret);
    return float4(ret, 1.0);
}
)hlsl";

auto ReadShaderBody(const std::filesystem::path& path) -> std::string
{
    std::ifstream input(path, std::ios::binary);
    if (!input)
        throw std::runtime_error("could not open file");

    std::string contents(MaxTransitionBytes + 1, '\0');
    input.read(contents.data(), contents.size());
    if (input.bad() || static_cast<size_t>(input.gcount()) > MaxTransitionBytes)
        throw std::runtime_error("could not read file or file exceeds 256 KiB");
    contents.resize(static_cast<size_t>(input.gcount()));
    if (contents.find('\0') != std::string::npos)
        throw std::runtime_error("expected a text transition file");
    if (contents.compare(0, 3, "\xef\xbb\xbf") == 0)
        contents.erase(0, 3);

    std::istringstream lines(contents);
    std::string line;
    while (std::getline(lines, line))
    {
        const auto first = line.find_first_not_of(" \t\r");
        if (first != std::string::npos && line.compare(first, 5, "code:") == 0)
        {
            auto body = line.substr(first + 5);
            body.push_back('\n');
            body.append(std::istreambuf_iterator<char>(lines), std::istreambuf_iterator<char>());
            return body;
        }
    }
    throw std::runtime_error("missing code: header");
}

} // namespace

namespace milkdrop {

auto FindCustomTransitions(const std::string& directory) -> std::vector<std::filesystem::path>
{
    std::vector<std::filesystem::path> paths;
    if (directory.empty())
        return paths;

    std::error_code error;
    const auto flags = std::filesystem::directory_options::skip_permission_denied;
    for (std::filesystem::directory_iterator entry(std::filesystem::u8path(directory), flags, error), end;
         !error && entry != end; entry.increment(error))
    {
        std::error_code statusError;
        if (!std::filesystem::is_regular_file(entry->symlink_status(statusError)))
            continue;
        auto extension = entry->path().extension().string();
        std::transform(extension.begin(), extension.end(), extension.begin(),
                       [](char value) { return value >= 'A' && value <= 'Z' ? value + ('a' - 'A') : value; });
        if (extension == ".bdtrans")
            paths.push_back(entry->path());
    }
    return paths;
}

auto TranslateCustomTransition(const std::filesystem::path& path) -> std::string
{
    std::string source(TransitionHeader);
    source.append(ReadShaderBody(path)).append(TransitionFooter);

    M4::Allocator allocator;
    M4::HLSLTree tree(&allocator);
    M4::HLSLParser parser(&allocator, &tree);
    std::string expanded;
    if (!parser.ApplyPreprocessor("", source.c_str(), source.size(), expanded))
        throw std::runtime_error("HLSL preprocessing failed");

    // Flip shader-space UVs at the sampler call so textures passed through a
    // helper function keep the same coordinate convention as direct samples.
    static const std::regex textureSample(R"(\btex2d\s*\()", std::regex::icase);
    expanded = std::regex_replace(expanded, textureSample, "bdSample2D(");
    expanded.insert(0, R"hlsl(
float4 bdSample2D(sampler2D sourceTexture, float2 uv)
{
    return tex2D(sourceTexture, float2(uv.x, 1.0 - uv.y));
}
)hlsl");

    if (!parser.Parse("", expanded.c_str(), expanded.size()))
        throw std::runtime_error("HLSL parsing failed");

#ifdef USE_GLES
    constexpr auto version = M4::GLSLGenerator::Version_300_ES;
#else
    constexpr auto version = M4::GLSLGenerator::Version_330;
#endif
    M4::GLSLGenerator generator;
    if (!generator.Generate(&tree, M4::GLSLGenerator::Target_FragmentShader, version, "bdTransition",
                            M4::GLSLGenerator::Options(M4::GLSLGenerator::Flag_AlternateNanPropagation)))
        throw std::runtime_error("GLSL generation failed");

    std::string glsl = generator.GetResult();
#ifdef USE_GLES
    // HLSL uses 32-bit integers. The GLES fragment default can evaluate
    // expressions such as Parallax's 65536 * 2 at only 16-bit precision.
    glsl.insert(glsl.find('\n') + 1, "precision highp int;\n");
#endif
    return glsl;
}

} // namespace milkdrop
