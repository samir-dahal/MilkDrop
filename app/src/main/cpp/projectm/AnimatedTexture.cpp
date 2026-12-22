#include "AnimatedTexture.hpp"

#include <algorithm>
#include <cctype>
#include <mutex>
#include <string_view>

namespace
{
JavaVM* vm{};
jclass textureClass{};
jmethodID openTexture{};
jmethodID updateTexture{};
jmethodID closeTexture{};
jfieldID textureId{}, width{}, height{};
std::once_flag initialized;

JNIEnv* Environment()
{
    JNIEnv* env{};
    if (vm) vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6);
    return env;
}

bool ClearException(JNIEnv* env)
{
    if (!env->ExceptionCheck()) return false;
    env->ExceptionClear();
    return true;
}

jstring PathString(JNIEnv* env, const std::string& path)
{
    auto bytes = env->NewByteArray(static_cast<jsize>(path.size()));
    if (!bytes) return nullptr;
    env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(path.size()),
        reinterpret_cast<const jbyte*>(path.data()));
    auto type = env->FindClass("java/lang/String");
    auto charset = env->NewStringUTF("UTF-8");
    auto ctor = type ? env->GetMethodID(type, "<init>", "([BLjava/lang/String;)V") : nullptr;
    auto value = ctor && charset && !env->ExceptionCheck()
        ? static_cast<jstring>(env->NewObject(type, ctor, bytes, charset)) : nullptr;
    env->DeleteLocalRef(charset);
    env->DeleteLocalRef(type);
    env->DeleteLocalRef(bytes);
    return value;
}
}

void milkdrop_init_animated_textures(JNIEnv* env)
{
    std::call_once(initialized, [env] {
        auto type = env->FindClass("com/milkdrop/visualizer/render/AnimatedPresetTexture");
        if (!type) { ClearException(env); return; }
        textureClass = static_cast<jclass>(env->NewGlobalRef(type));
        env->DeleteLocalRef(type);
        if (!textureClass) { ClearException(env); return; }
        openTexture = env->GetStaticMethodID(textureClass, "open",
            "(Ljava/lang/String;)Lcom/milkdrop/visualizer/render/AnimatedPresetTexture;");
        if (ClearException(env)) return;
        updateTexture = env->GetMethodID(textureClass, "update", "()V");
        if (ClearException(env)) return;
        closeTexture = env->GetMethodID(textureClass, "close", "(Z)V");
        if (ClearException(env)) return;
        textureId = env->GetFieldID(textureClass, "textureId", "I");
        if (ClearException(env)) return;
        width = env->GetFieldID(textureClass, "width", "I");
        if (ClearException(env)) return;
        height = env->GetFieldID(textureClass, "height", "I");
        if (!ClearException(env)) env->GetJavaVM(&vm);
    });
}

namespace milkdrop
{
bool IsAnimatedTexture(const std::string& path)
{
    auto dot = path.rfind('.');
    if (dot == std::string::npos) return false;
    auto suffix = path.substr(dot);
    std::transform(suffix.begin(), suffix.end(), suffix.begin(),
        [](unsigned char ch) { return static_cast<char>(std::tolower(ch)); });
    constexpr std::string_view types{
        ".gif,.webp,.webm,.mkv,.flv,.vob,.ogv,.mng,.avi,.mts,.m2ts,.ts,.mov,.qt,.wmv,.yuv,"
        ".rm,.rmvb,.viv,.asf,.amv,.mp4,.m4p,.mp2,.mpe,.mpv,.mpg,.mpeg,.m2v,.m4v,.svi,.3gp,"
        ".3g2,.mxf,.roq,.nsv,.f4v,.f4p,.f4a,.f4b,"};
    return types.find(suffix + ",") != std::string_view::npos;
}

std::shared_ptr<AnimatedTexture> AnimatedTexture::Open(const std::string& path)
{
    auto env = Environment();
    if (!env || !IsAnimatedTexture(path)) return {};
    auto value = PathString(env, path);
    if (ClearException(env) || !value) return {};
    auto local = env->CallStaticObjectMethod(textureClass, openTexture, value);
    env->DeleteLocalRef(value);
    if (ClearException(env) || !local) return {};
    auto result = std::make_shared<AnimatedTexture>();
    result->m_context = eglGetCurrentContext();
    result->m_object = env->NewGlobalRef(local);
    if (ClearException(env) || !result->m_object)
    {
        env->CallVoidMethod(local, closeTexture, JNI_TRUE);
        ClearException(env);
        env->DeleteLocalRef(local);
        return {};
    }
    result->textureId = env->GetIntField(local, ::textureId);
    result->width = env->GetIntField(local, ::width);
    result->height = env->GetIntField(local, ::height);
    env->DeleteLocalRef(local);
    if (result->textureId == 0 || result->width <= 0 || result->height <= 0) return {};
    return result;
}

void AnimatedTexture::Update() const
{
    if (m_context != eglGetCurrentContext()) return;
    if (auto env = Environment())
    {
        env->CallVoidMethod(m_object, updateTexture);
        ClearException(env);
    }
}

AnimatedTexture::~AnimatedTexture()
{
    if (!m_object) return;
    JNIEnv* env = Environment();
    bool attached = false;
    if (!env && vm && vm->AttachCurrentThread(&env, nullptr) == JNI_OK) attached = true;
    if (env)
    {
        env->CallVoidMethod(m_object, closeTexture,
            static_cast<jboolean>(m_context == eglGetCurrentContext() && m_context != EGL_NO_CONTEXT));
        ClearException(env);
        env->DeleteGlobalRef(m_object);
    }
    if (attached) vm->DetachCurrentThread();
}
}

