#include <android/log.h>
#include <android/native_activity.h>
#include <dlfcn.h>
#include <jni.h>
#include <cstddef>

namespace {
constexpr const char *kTag = "KIXRaylibHost";
void *g_runtimeHandle = nullptr;
void *g_gameHandle = nullptr;

void fail(ANativeActivity *activity, const char *message) {
    __android_log_print(ANDROID_LOG_ERROR, kTag, "%s", message);
    if (activity != nullptr) ANativeActivity_finish(activity);
}

jstring stringExtra(JNIEnv *env, jobject intent, const char *key) {
    jclass type = env->GetObjectClass(intent);
    if (type == nullptr) return nullptr;
    jmethodID getter = env->GetMethodID(type, "getStringExtra", "(Ljava/lang/String;)Ljava/lang/String;");
    if (getter == nullptr) return nullptr;
    jstring name = env->NewStringUTF(key);
    return name == nullptr ? nullptr : static_cast<jstring>(env->CallObjectMethod(intent, getter, name));
}
}

extern "C" void ANativeActivity_onCreate(ANativeActivity *activity, void *savedState, size_t savedStateSize) {
    if (activity == nullptr || activity->env == nullptr || activity->clazz == nullptr) {
        fail(activity, "NativeActivity context unavailable");
        return;
    }
    JNIEnv *env = activity->env;
    jclass activityType = env->GetObjectClass(activity->clazz);
    if (activityType == nullptr) { fail(activity, "Cannot inspect NativeActivity"); return; }
    jmethodID getIntent = env->GetMethodID(activityType, "getIntent", "()Landroid/content/Intent;");
    if (getIntent == nullptr) { fail(activity, "Cannot retrieve activity intent"); return; }
    jobject intent = env->CallObjectMethod(activity->clazz, getIntent);
    if (intent == nullptr) { fail(activity, "Activity intent is empty"); return; }

    jstring runtimePath = stringExtra(env, intent, "kix.cxx_runtime");
    jstring gamePath = stringExtra(env, intent, "kix.game_library");
    if (runtimePath == nullptr || gamePath == nullptr) {
        fail(activity, "Raylib module or C++ runtime path missing");
        return;
    }

    const char *runtime = env->GetStringUTFChars(runtimePath, nullptr);
    if (runtime == nullptr) { fail(activity, "Cannot decode C++ runtime path"); return; }
    g_runtimeHandle = dlopen(runtime, RTLD_NOW | RTLD_GLOBAL);
    env->ReleaseStringUTFChars(runtimePath, runtime);
    if (g_runtimeHandle == nullptr) {
        const char *reason = dlerror();
        __android_log_print(ANDROID_LOG_ERROR, kTag, "C++ runtime load failed: %s", reason ? reason : "unknown");
        ANativeActivity_finish(activity);
        return;
    }

    const char *path = env->GetStringUTFChars(gamePath, nullptr);
    if (path == nullptr) { fail(activity, "Cannot decode Raylib module path"); return; }
    g_gameHandle = dlopen(path, RTLD_NOW | RTLD_LOCAL);
    env->ReleaseStringUTFChars(gamePath, path);
    if (g_gameHandle == nullptr) {
        const char *reason = dlerror();
        __android_log_print(ANDROID_LOG_ERROR, kTag, "Raylib module load failed: %s", reason ? reason : "unknown");
        ANativeActivity_finish(activity);
        return;
    }

    using GameOnCreate = void (*)(ANativeActivity *, void *, size_t);
    auto entry = reinterpret_cast<GameOnCreate>(dlsym(g_gameHandle, "ANativeActivity_onCreate"));
    if (entry == nullptr) {
        const char *reason = dlerror();
        __android_log_print(ANDROID_LOG_ERROR, kTag, "Raylib entry missing: %s", reason ? reason : "symbol not found");
        ANativeActivity_finish(activity);
        return;
    }
    __android_log_print(ANDROID_LOG_INFO, kTag, "Starting Raylib game module in KIX");
    entry(activity, savedState, savedStateSize);
}
