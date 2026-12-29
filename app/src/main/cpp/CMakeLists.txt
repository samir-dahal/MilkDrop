cmake_minimum_required(VERSION 3.22.1)
project(milkdropjni)
set(ENABLE_SYSTEM_PROJECTM_EVAL OFF CACHE BOOL "" FORCE)

# Build libprojectM (and projectm-playlist, same repo) from source as a
# dynamically-linked shared library, per the project requirements — this
# keeps LGPL-2.1 compliance simple and keeps presets/API in sync with the
# vendored submodule source rather than a prebuilt CI artifact.
set(BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)
set(ENABLE_PLAYLIST ON CACHE BOOL "" FORCE)
set(ENABLE_SDL_UI OFF CACHE BOOL "" FORCE)
set(ENABLE_TESTING OFF CACHE BOOL "" FORCE)
set(BUILD_TESTING OFF CACHE BOOL "" FORCE)
set(ENABLE_EMSCRIPTEN OFF CACHE BOOL "" FORCE)

get_filename_component(PROJECTM_SOURCE_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../../../../native/projectm ABSOLUTE)

# projectM's generated version.h reads CMAKE_PROJECT_VERSION_*, which only the *top-level*
# project() sets — i.e. this wrapper, not projectM — so a fresh configure left them empty and
# ProjectMCWrapper.cpp failed to compile. Mirror the submodule's own declared version instead.
file(READ ${PROJECTM_SOURCE_DIR}/CMakeLists.txt PROJECTM_CMAKE_CONTENT)
string(REGEX MATCH "project\\(libprojectM[^)]*VERSION ([0-9]+)\\.([0-9]+)\\.([0-9]+)" PROJECTM_VERSION_DECLARATION "${PROJECTM_CMAKE_CONTENT}")
if(NOT PROJECTM_VERSION_DECLARATION)
    message(FATAL_ERROR "Couldn't read libprojectM's version from its CMakeLists.txt.")
endif()
set(CMAKE_PROJECT_VERSION "${CMAKE_MATCH_1}.${CMAKE_MATCH_2}.${CMAKE_MATCH_3}")
set(CMAKE_PROJECT_VERSION_MAJOR ${CMAKE_MATCH_1})
set(CMAKE_PROJECT_VERSION_MINOR ${CMAKE_MATCH_2})
set(CMAKE_PROJECT_VERSION_PATCH ${CMAKE_MATCH_3})

add_subdirectory(${PROJECTM_SOURCE_DIR} ${CMAKE_CURRENT_BINARY_DIR}/projectm_build)

# Build-time patches to projectM sources, applied to build-dir copies so the vendored submodule
# stays untouched.

# Where the patched copy of a target's source goes: inside the target's own binary dir, which keeps
# object file paths short (sources outside it get long "__/__/..." paths that can pass MAX_PATH).
function(projectm_patched_path TARGET SOURCE_ABS OUT_VAR)
    get_target_property(TARGET_SOURCE_DIR ${TARGET} SOURCE_DIR)
    get_target_property(TARGET_BINARY_DIR ${TARGET} BINARY_DIR)
    file(RELATIVE_PATH SOURCE_REL ${TARGET_SOURCE_DIR} ${SOURCE_ABS})
    set(${OUT_VAR} ${TARGET_BINARY_DIR}/patched/${SOURCE_REL} PARENT_SCOPE)
endfunction()

# Re-runs the configure (and so the patch) when an original changes. Each file only once: Ninja
# rejects a configure dependency listed twice.
function(add_configure_dependency FILE_PATH)
    get_property(DEPENDS DIRECTORY PROPERTY CMAKE_CONFIGURE_DEPENDS)
    if(NOT FILE_PATH IN_LIST DEPENDS)
        set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS ${FILE_PATH})
    endif()
endfunction()

# Arguments after SRC_REL are FIND/REPLACE pairs, read one by one through ARGV<n> so semicolons in
# them survive. Every FIND must be present, so an upstream change fails the configure instead of
# silently dropping a patch.
function(patch_projectm_source TARGET SRC_REL)
    set(SRC ${PROJECTM_SOURCE_DIR}/${SRC_REL})
    projectm_patched_path(${TARGET} ${SRC} PATCHED)
    add_configure_dependency(${SRC})
    file(READ ${SRC} CONTENT)
    math(EXPR LAST "${ARGC} - 1")
    foreach(I RANGE 2 ${LAST} 2)
        math(EXPR J "${I} + 1")
        set(FIND "${ARGV${I}}")
        set(REPLACE "${ARGV${J}}")
        string(FIND "${CONTENT}" "${FIND}" POS)
        if(POS EQUAL -1)
            message(FATAL_ERROR "${SRC_REL} no longer contains \"${FIND}\"; revisit this patch.")
        endif()
        string(REPLACE "${FIND}" "${REPLACE}" CONTENT "${CONTENT}")
    endforeach()
    file(WRITE ${PATCHED} "${CONTENT}")

    # Point the target at the copy (a no-op if mirror_projectm_dir already did).
    get_target_property(TARGET_DIR ${TARGET} SOURCE_DIR)
    get_target_property(SOURCES ${TARGET} SOURCES)
    set(NEW_SOURCES)
    foreach(SOURCE IN LISTS SOURCES)
        get_filename_component(SOURCE_ABS ${SOURCE} ABSOLUTE BASE_DIR ${TARGET_DIR})
        if(SOURCE_ABS STREQUAL SRC)
            set(SOURCE ${PATCHED})
        endif()
        list(APPEND NEW_SOURCES ${SOURCE})
    endforeach()
    set_property(TARGET ${TARGET} PROPERTY SOURCES ${NEW_SOURCES})
endfunction()

# Copies all of a target's C++ sources under DIR_REL into the patched tree and builds those
# instead. Needed before patching a header: the sources include it with quotes, which resolves
# next to the including file before any include path, so a lone patched copy would be ignored.
function(mirror_projectm_dir TARGET DIR_REL)
    set(SRC_DIR ${PROJECTM_SOURCE_DIR}/${DIR_REL})
    get_target_property(TARGET_DIR ${TARGET} SOURCE_DIR)
    get_target_property(SOURCES ${TARGET} SOURCES)
    set(NEW_SOURCES)
    foreach(SOURCE IN LISTS SOURCES)
        get_filename_component(SOURCE_ABS ${SOURCE} ABSOLUTE BASE_DIR ${TARGET_DIR})
        cmake_path(IS_PREFIX SRC_DIR ${SOURCE_ABS} NORMALIZE IN_DIR)
        if(IN_DIR AND SOURCE_ABS MATCHES "\\.(cpp|hpp|h)$")
            projectm_patched_path(${TARGET} ${SOURCE_ABS} SOURCE)
            add_configure_dependency(${SOURCE_ABS})
            get_filename_component(SOURCE_DST_DIR ${SOURCE} DIRECTORY)
            file(MAKE_DIRECTORY ${SOURCE_DST_DIR})
            file(COPY_FILE ${SOURCE_ABS} ${SOURCE} ONLY_IF_DIFFERENT)
        endif()
        list(APPEND NEW_SOURCES ${SOURCE})
    endforeach()
    set_property(TARGET ${TARGET} PROPERTY SOURCES ${NEW_SOURCES})
    projectm_patched_path(${TARGET} ${SRC_DIR} DST_DIR)
    target_include_directories(${TARGET} BEFORE PUBLIC ${DST_DIR})
endfunction()

include(${CMAKE_CURRENT_SOURCE_DIR}/projectm/BeatAnalysis.cmake)

# Mirror renderer headers before extending texture/sampler layouts.
mirror_projectm_dir(Renderer src/libprojectM/Renderer)

# hlslparser's headers get patched below, and MilkdropShader.cpp includes them too (through the
# PUBLIC include dir this prepends), so every user sees the same class layout.
mirror_projectm_dir(hlslparser vendor/hlslparser/src)

# hlslparser (transpiles every preset's HLSL shaders to GLSL on each preset load):
# - It builds a fresh std::locale("C") for every float literal it parses or prints. In libc++
#   constructing a *named* locale re-initialises all its facets (time_get format analysis, getenv,
#   allocations), which profiled at a large share of each preset switch's GL-thread stall.
#   std::locale::classic() is the same "C" locale as a shared static instance.
# - Its parser error logging hook is disabled upstream; send the formatted line and reason to
#   logcat instead.
patch_projectm_source(hlslparser vendor/hlslparser/src/Engine.cpp
    "std::locale(\"C\")" "std::locale::classic()"
    "void Log_ErrorArgList(" "#include <android/log.h>\nvoid Log_ErrorArgList("
    "//LOG_ERROR(\"[HLSLParser] \" + std::string(buffer.data()));"
    "__android_log_print(ANDROID_LOG_WARN, \"MilkDropShader\", \"%s\", buffer.data());"
)
# Its errors only give a line number in projectM's internally rewritten source; add the source text
# at the error so the failing construct can be read straight from logcat.
patch_projectm_source(hlslparser vendor/hlslparser/src/HLSLTokenizer.cpp
    [=[Log_Error("%s(%d) : %s\n", m_fileName, m_lineNumber, buffer);]=]
    [=[const char* nearEnd = m_bufferPrevious;
    while (nearEnd < m_bufferEnd && *nearEnd != '\n' && nearEnd - m_bufferPrevious < 80) ++nearEnd;
    Log_Error("%s(%d) : %s, at: %.*s\n", m_fileName, m_lineNumber, buffer, int(nearEnd - m_bufferPrevious), m_bufferPrevious);]=]
)
# Parser fixes for shaders that compile in MilkDrop (DirectX) but not through hlslparser:
# - Its vector sincos(x, out s, out c) overloads declare s as a scalar, so "sincos(v3, s, c)" cast
#   s to float - no longer an out-able variable, and the GLSL didn't compile.
# - tanh/sinh/cosh are HLSL intrinsics it doesn't know (GLSL ES 3.0 has them under the same names).
# - It brackets every macro expansion, so with projectM's "#define aspect _c0" a preset declaring
#   its own "float aspect = aspect.x/aspect.y;" became "float (_c0) = ..." - a syntax error. A
#   plain name or member chain doesn't need brackets, only spaces (the preprocessor doesn't keep
#   the whitespace around the macro, so "return saturate" would become "returnsaturate").
# - It declared a variable before parsing its initialiser, so in that same line "_c0.y" read the
#   new scalar. GLSL starts the scope after the initialiser, so the generated code is then correct.
patch_projectm_source(hlslparser vendor/hlslparser/src/HLSLParser.cpp
    [=[Intrinsic( "sincos", HLSLBaseType_Void,  HLSLBaseType_Float2,  HLSLBaseType_Float,  HLSLBaseType_Float2 ),]=]
    [=[Intrinsic( "sincos", HLSLBaseType_Void,  HLSLBaseType_Float2,  HLSLBaseType_Float2, HLSLBaseType_Float2 ),]=]
    [=[Intrinsic( "sincos", HLSLBaseType_Void,  HLSLBaseType_Float3,  HLSLBaseType_Float,  HLSLBaseType_Float3 ),]=]
    [=[Intrinsic( "sincos", HLSLBaseType_Void,  HLSLBaseType_Float3,  HLSLBaseType_Float3, HLSLBaseType_Float3 ),]=]
    [=[Intrinsic( "sincos", HLSLBaseType_Void,  HLSLBaseType_Float4,  HLSLBaseType_Float,  HLSLBaseType_Float4 ),]=]
    [=[Intrinsic( "sincos", HLSLBaseType_Void,  HLSLBaseType_Float4,  HLSLBaseType_Float4, HLSLBaseType_Float4 ),]=]
    [=[INTRINSIC_FLOAT1_FUNCTION( "tan" ),]=]
    [=[INTRINSIC_FLOAT1_FUNCTION( "tan" ),
        INTRINSIC_FLOAT1_FUNCTION( "tanh" ),
        INTRINSIC_FLOAT1_FUNCTION( "sinh" ),
        INTRINSIC_FLOAT1_FUNCTION( "cosh" ),]=]
    [=[                    sourcePreprocessed.append("(");
                    sourcePreprocessed.append(m_macros[i]->value);
                    sourcePreprocessed.append(")");]=]
    [=[                    const char* value = m_macros[i]->value;
                    bool isPlainName = isalpha(value[0]) || value[0] == '_';
                    for (const char* c = value; *c != 0 && isPlainName; ++c)
                    {
                        isPlainName = isalnum(*c) || *c == '_' || *c == '.';
                    }
                    sourcePreprocessed.append(isPlainName ? " " : "(");
                    sourcePreprocessed.append(value);
                    sourcePreprocessed.append(isPlainName ? " " : ")");]=]
    [=[        DeclareVariable( declaration2->name, declaration2->type );

        // Handle option assignment of the declared variables(s).
        if (!ParseDeclarationAssignment( declaration2 )) {
            return false;
        }]=]
    [=[        // Handle option assignment of the declared variables(s).
        if (!ParseDeclarationAssignment( declaration2 )) {
            return false;
        }

        DeclareVariable( declaration2->name, declaration2->type );]=]
)

# A preset variable named like a GLSL built-in function ("float cross;") is a redeclaration error in
# GLSL ES. hlslparser already renames GLSL-only reserved words; add the built-in function names it
# shares with HLSL, but keep calls to them as they are (GLSL doesn't allow user functions with
# those names, so a call by that name is always the built-in).
patch_projectm_source(hlslparser vendor/hlslparser/src/GLSLGenerator.h
    "s_numReservedWords = 10;" "s_numReservedWords = 13 + 24;"
)
patch_projectm_source(hlslparser vendor/hlslparser/src/GLSLGenerator.cpp
    [=[        "sample",]=]
    [=[        "sample", "smooth", "active", "flat",
        // GLSL built-in functions; must stay last (see kFirstBuiltinFunctionWord).
        "cross", "dot", "length", "distance", "normalize", "reflect", "refract", "step", "sign", "min", "max", "clamp", "pow", "exp", "log", "sqrt", "abs", "floor", "ceil", "sin", "cos", "tan", "radians", "degrees",]=]
    [=[const char* GLSLGenerator::s_reservedWord[] =]=]
    [=[static const int kFirstBuiltinFunctionWord = 13;
const char* GLSLGenerator::s_reservedWord[] =]=]
    [=[OutputIdentifier(functionName);]=]
    [=[bool isBuiltinFunctionCall = false;
            for (int i = kFirstBuiltinFunctionWord; i < s_numReservedWords; ++i)
            {
                isBuiltinFunctionCall = isBuiltinFunctionCall || String_Equal(s_reservedWord[i], functionName);
            }
            if (isBuiltinFunctionCall) m_writer.Write("%s", functionName);
            else OutputIdentifier(functionName);]=]
)

# When the GPU driver rejects a shader, its log only gives GLSL line numbers in code generated at
# runtime; log those lines too.
patch_projectm_source(Renderer src/libprojectM/Renderer/Shader.cpp
    [=[GLuint Shader::CompileShader(]=]
    [=[static void LogFailedShaderLines(const std::string& source, const char* errorLog)
{
    for (const char* line = errorLog; *line != 0;)
    {
        int lineNumber = 0;
        if (sscanf(line, "%*d:%d:", &lineNumber) == 1 && lineNumber > 0)
        {
            size_t start = 0;
            for (int i = 1; i < lineNumber && start != std::string::npos; ++i)
            {
                start = source.find('\n', start);
                if (start != std::string::npos) ++start;
            }
            if (start != std::string::npos)
            {
                __android_log_print(ANDROID_LOG_WARN, "MilkDropShader", "  line %d: %s", lineNumber,
                                    source.substr(start, source.find('\n', start) - start).c_str());
            }
        }
        const char* next = strchr(line, '\n');
        if (next == nullptr) break;
        line = next + 1;
    }
}

GLuint Shader::CompileShader(]=]
    [=[const auto* shaderSourceCStr = source.c_str();]=]
    [=[const auto* shaderSourceCStr = source.c_str();
#ifdef USE_GLES
    // A half-precision UV can round to the adjacent texel at phone resolutions.
    // Keep full precision through built-in warp, feedback, and compositing passes.
    std::string highPrecisionSource;
    constexpr char mediumFloat[] = "precision mediump float;";
    const auto firstLine = source.find('\n');
    if (firstLine != std::string::npos)
    {
        const auto precision = source.find_first_not_of(" \t\r\n", firstLine + 1);
        if (precision != std::string::npos &&
            source.compare(precision, sizeof(mediumFloat) - 1, mediumFloat) == 0)
        {
            highPrecisionSource = source;
            highPrecisionSource.replace(precision, sizeof(mediumFloat) - 1,
                                        "precision highp float; precision highp sampler2D;");
            shaderSourceCStr = highPrecisionSource.c_str();
        }
    }
#endif]=]
    [=[    std::string compileError =]=]
    [=[    LogFailedShaderLines(shaderSourceCStr, message.data());
    std::string compileError =]=]
    [=[#include "Shader.hpp"]=]
    [=[#include "Shader.hpp"
#include <android/log.h>
#include <cstdio>
#include <cstring>]=]
)

# MilkDrop 3 raised the custom shape and custom wave slots from 4 each to 16; presets using slots
# 4-15 lose those shapes/waves without this. Only MilkdropPreset uses these constants.
mirror_projectm_dir(MilkdropPreset src/libprojectM/MilkdropPreset)
patch_projectm_source(MilkdropPreset src/libprojectM/MilkdropPreset/Constants.hpp
    "CustomWaveformCount = 4" "CustomWaveformCount = 16"
    "CustomShapeCount = 4" "CustomShapeCount = 16"
)

# projectM silently falls back to a default shader (or none) when a preset's warp/composite shader
# fails to translate or compile. Forward these errors directly to logcat even without an
# application logging callback, omitting any full shader source appended to the message.
set(SHADER_ERROR_LOG [=[__android_log_print(ANDROID_LOG_WARN, "MilkDropShader", "%s shader: %s", STAGE, ex.message().substr(0, ex.message().find("\nSource:")).c_str())]=])
string(REPLACE "STAGE" "\"composite\"" COMPOSITE_LOG "${SHADER_ERROR_LOG}")
patch_projectm_source(MilkdropPreset src/libprojectM/MilkdropPreset/FinalComposite.cpp
    "#include \"FinalComposite.hpp\"" "#include \"FinalComposite.hpp\"\n#include <android/log.h>"
    [=[LOG_WARN("[FinalComposite] Error loading composite warp shader code: " + ex.message() + " - Using fallback shader.");]=]
    "${COMPOSITE_LOG};"
    [=[LOG_WARN("[FinalComposite] Error compiling composite warp shader code - Using fallback shader.");]=]
    "${COMPOSITE_LOG};"
)
string(REPLACE "STAGE" "\"warp\"" WARP_LOG "${SHADER_ERROR_LOG}")
patch_projectm_source(MilkdropPreset src/libprojectM/MilkdropPreset/PerPixelMesh.cpp
    "#include \"PerPixelMesh.hpp\"" "#include \"PerPixelMesh.hpp\"\n#include <android/log.h>"
    [=[LOG_ERROR("[PerPixelMesh] Error loading warp shader code:" + ex.message());]=]
    "${WARP_LOG};"
    "catch (Renderer::ShaderException&)" "catch (Renderer::ShaderException& ex)"
    [=[LOG_ERROR("[PerPixelMesh] Error compiling warp shader code.");]=]
    "${WARP_LOG};"
)

# Samplers declared by plain names, individually or in comma-separated lists, need the
# "sampler_" prefix expected by projectM's texture loader.
patch_projectm_source(MilkdropPreset src/libprojectM/MilkdropPreset/MilkdropShader.cpp
    [=[using libprojectM::MilkdropPreset::MilkdropStaticShaders;]=]
    [=[using libprojectM::MilkdropPreset::MilkdropStaticShaders;

// Renames samplers declared by a plain texture name ("sampler MilkDrop3_001;"), and their uses, to
// the "sampler_" form projectM binds textures to.
static void PrefixPlainSamplerNames(std::string& program)
{
    static const std::regex plainSamplerDeclaration(R"(\bsampler(?:2D|3D)?\s+((?:[A-Za-z_]\w*\s*,\s*)*[A-Za-z_]\w*)\s*;)");
    static const std::regex identifier(R"([A-Za-z_]\w*)");
    const std::string stripped = Utils::StripComments(program);
    std::set<std::string> plainNames;
    for (std::sregex_iterator it(stripped.begin(), stripped.end(), plainSamplerDeclaration), end; it != end; ++it)
    {
        const std::string names = (*it)[1];
        for (std::sregex_iterator nameIt(names.begin(), names.end(), identifier), nameEnd; nameIt != nameEnd; ++nameIt)
        {
            const std::string name = nameIt->str();
            if (Utils::ToLower(name).rfind("sampler_", 0) != 0) plainNames.insert(name);
        }
    }
    // MilkDrop also accepts a bare random sampler directly in texture calls,
    // including when only its sampler_randXX alias was declared.
    static const std::regex bareRandomSampler(R"(\btex(?:1D|2D|3D|CUBE)(?:lod|bias|grad)?\s*\(\s*((?:(?:fc|cf|fw|wf|pc|cp|pw|wp)_)?rand[0-9]{2}(?:_[A-Za-z0-9_]+)?)\b)");
    for (std::sregex_iterator it(stripped.begin(), stripped.end(), bareRandomSampler), end; it != end; ++it)
    {
        plainNames.insert((*it)[1]);
    }
    for (const auto& name : plainNames)
    {
        program = std::regex_replace(program, std::regex("\\b" + name + "\\b"), "sampler_" + name);
    }
}]=]
    [=[    GetReferencedSamplers(m_preprocessedCode);]=]
    [=[    PrefixPlainSamplerNames(m_preprocessedCode);
    GetReferencedSamplers(m_preprocessedCode);]=]
)

include(${CMAKE_CURRENT_SOURCE_DIR}/projectm/ScreenDependentRendering.cmake)
# projectM master now ships the same integer multiplication overloads.
# Backport them only when the old floating-point overload is present.
file(READ "${PROJECTM_SOURCE_DIR}/vendor/hlslparser/src/GLSLGenerator.cpp" HLSL_GLSL_SOURCE)
set(OLD_INTEGER_MULTIPLY [=[m_writer.WriteLine(0, "float %s(int i_x, int i_y) { float x=float(i_x); float y=float(i_y); if (x == 0.0 || y == 0.0) { return 0.0; } else { return (x * y); } }", m_altMultFunction);]=])
string(FIND "${HLSL_GLSL_SOURCE}" "${OLD_INTEGER_MULTIPLY}" OLD_INTEGER_MULTIPLY_POSITION)
if(NOT OLD_INTEGER_MULTIPLY_POSITION EQUAL -1)
    patch_projectm_copy(hlslparser vendor/hlslparser/src/GLSLGenerator.cpp
        "${OLD_INTEGER_MULTIPLY}"
        [=[m_writer.WriteLine(0, "int %s(int x, int y) { return x * y; }", m_altMultFunction);
        m_writer.WriteLine(0, "ivec2 %s(ivec2 x, ivec2 y) { return x * y; }", m_altMultFunction);
        m_writer.WriteLine(0, "ivec3 %s(ivec3 x, ivec3 y) { return x * y; }", m_altMultFunction);
        m_writer.WriteLine(0, "ivec4 %s(ivec4 x, ivec4 y) { return x * y; }", m_altMultFunction);]=]
    )
endif()
include(${CMAKE_CURRENT_SOURCE_DIR}/projectm/ShaderConditionals.cmake)
include(${CMAKE_CURRENT_SOURCE_DIR}/projectm/ShaderAudio.cmake)
include(${CMAKE_CURRENT_SOURCE_DIR}/projectm/ShaderCompatibility.cmake)
include(${CMAKE_CURRENT_SOURCE_DIR}/projectm/RandomTextures.cmake)
include(${CMAKE_CURRENT_SOURCE_DIR}/projectm/ShaderInputs.cmake)
include(${CMAKE_CURRENT_SOURCE_DIR}/projectm/MotionVectors.cmake)
include(${CMAKE_CURRENT_SOURCE_DIR}/projectm/PresetTiming.cmake)
include(${CMAKE_CURRENT_SOURCE_DIR}/projectm/LegacyRendering.cmake)
include(${CMAKE_CURRENT_SOURCE_DIR}/projectm/WaveformCompatibility.cmake)
include(${CMAKE_CURRENT_SOURCE_DIR}/projectm/ShaderStateCompatibility.cmake)
include(${CMAKE_CURRENT_SOURCE_DIR}/projectm/BeatDropWaveforms.cmake)
include(${CMAKE_CURRENT_SOURCE_DIR}/projectm/PredefinedVariables.cmake)
include(${CMAKE_CURRENT_SOURCE_DIR}/projectm/PresetRenderingCompatibility.cmake)
include(${CMAKE_CURRENT_SOURCE_DIR}/projectm/AnimatedTextures.cmake)
include(${CMAKE_CURRENT_SOURCE_DIR}/projectm/FeedbackResize.cmake)
include(${CMAKE_CURRENT_SOURCE_DIR}/projectm/ShapeBatching.cmake)
include(${CMAKE_CURRENT_SOURCE_DIR}/projectm/BetaPresetFeatures.cmake)

include(${CMAKE_CURRENT_SOURCE_DIR}/projectm/CustomTransitions.cmake)
include(${CMAKE_CURRENT_SOURCE_DIR}/projectm/HdrComposite.cmake)
include(${CMAKE_CURRENT_SOURCE_DIR}/projectm/TouchColors.cmake)

find_library(log-lib log)
target_link_libraries(projectM PRIVATE ${log-lib})

# projectM's build appends a "d" debug postfix and gives the playlist library an
# "-4-playlist" suffixed name; pin both to fixed names so ProjectMBridge's
# System.loadLibrary calls don't need to vary by build type.
set_target_properties(projectM PROPERTIES DEBUG_POSTFIX "")
set_target_properties(projectM_playlist PROPERTIES DEBUG_POSTFIX "" OUTPUT_NAME "projectM_playlist")

add_library(milkdropjni SHARED milkdrop_jni.cpp)
set_target_properties(milkdropjni PROPERTIES DEBUG_POSTFIX "")

target_include_directories(milkdropjni PRIVATE
    ${PROJECTM_SOURCE_DIR}/src/api/include
    ${PROJECTM_SOURCE_DIR}/src/playlist/api
)

target_link_libraries(milkdropjni
    PRIVATE
    projectM
    projectM_playlist
    ${log-lib}
)
