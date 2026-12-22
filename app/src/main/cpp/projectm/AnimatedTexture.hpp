#pragma once

#include <EGL/egl.h>
#include <jni.h>
#include <memory>
#include <string>

namespace milkdrop
{
class AnimatedTexture
{
public:
    static std::shared_ptr<AnimatedTexture> Open(const std::string& path);
    ~AnimatedTexture();
    void Update() const;

    int textureId{};
    int width{};
    int height{};

private:
    jobject m_object{};
    EGLContext m_context{EGL_NO_CONTEXT};
};

bool IsAnimatedTexture(const std::string& path);
}

extern "C" __attribute__((visibility("default"))) void milkdrop_init_animated_textures(JNIEnv* env);
